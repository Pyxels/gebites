# A NixOS VM with the module: the server starts within its sandbox and serves the web app, registers a player, logs a wrong invite code
# without the code, offers Polar without leaking its secrets, makes a backup, and the admin command renames a player
# while the server is stopped
{
  self,
  pkgs,
}: let
  clientSecret = "vm-test-polar-client-secret";
  sealSecret = "vm-test-polar-seal-secret-0123456789abcdef";
  webhookSecret = "vm-test-polar-webhook-secret";

  # Stores a webhook secret as the server would after setting up Polar's webhook: sealed with the seal secret
  # (SecretVault: HKDF-SHA256, AES-256-GCM, associated data "webhook")
  sealWebhook =
    pkgs.writers.writePython3 "seal-webhook" {
      libraries = [pkgs.python3Packages.cryptography];
      flakeIgnore = ["E501"];
    } ''
      import base64
      import hashlib
      import hmac
      import os
      from cryptography.hazmat.primitives.ciphers.aead import AESGCM

      secret = "${sealSecret}".strip().encode()
      prk = hmac.new(b"gebites polar vault", secret, hashlib.sha256).digest()
      info = b"polar-token aes-256-gcm v1"
      key = hmac.new(prk, info + b"\x01", hashlib.sha256).digest()
      nonce = os.urandom(12)
      sealed = nonce + AESGCM(key).encrypt(nonce, b"${webhookSecret}", b"webhook")
      text = base64.urlsafe_b64encode(sealed).decode().rstrip("=")
      print(
          "INSERT INTO polar_webhook(id, webhook_id, url, sealed_secret, created_at) "
          f"VALUES (1, 'vm-hook', 'http://127.0.0.1:8473/api/v1/polar/webhook', 'v1.{text}', 0);"
      )
    '';
in
  pkgs.testers.runNixOSTest {
    name = "gebites";
    nodes.machine = {
      imports = [self.nixosModules.default];
      environment = {
        etc = {
          "gebites-invite".text = "vm-test-invite";
          "gebites-polar-client".text = clientSecret;
          "gebites-polar".text = sealSecret;
        };
        systemPackages = [pkgs.curl pkgs.openssl pkgs.sqlite];
      };
      services.gebites = {
        enable = true;
        inviteCodeFile = "/etc/gebites-invite";
        # Polar as without a public address: no webhook set up, so nothing reaches out to Polar in the test. https,
        # so the server pushes (nothing in the test goes to this address)
        publicUrl = "https://gebites.test";
        polar = {
          clientId = "vm-test-client";
          clientSecretFile = "/etc/gebites-polar-client";
          secretFile = "/etc/gebites-polar";
          webhook = false;
        };
        backup = {
          enable = true;
          keep = 2;
        };
      };
      virtualisation.memorySize = 2048;
    };
    testScript = ''
      import json

      api = "http://127.0.0.1:8473/api/v1"
      machine.wait_for_unit("gebites.service")
      machine.wait_for_open_port(8473)

      def register(name, code):
          body = json.dumps({"name": name, "colorIndex": 0, "inviteCode": code})
          # The status code; the body goes to /tmp/out
          return machine.succeed(
              f"curl -s -o /tmp/out -w '%{{http_code}}' -H 'Content-Type: application/json' -d '{body}' {api}/register"
          )

      with subtest("web app"):
          page = machine.succeed("curl -sf http://127.0.0.1:8473/")
          assert "<html" in page.lower(), page[:200]
          # Glyphs of the map style lie under a folder with spaces in its name
          machine.succeed("curl -sf -o /dev/null 'http://127.0.0.1:8473/glyphs/Noto%20Sans%20Bold/0-255.pbf'")
          # Unknown paths outside /api get the app, unknown API paths stay 404
          machine.succeed("curl -sf http://127.0.0.1:8473/leaderboard | grep -qi '<html'")
          assert machine.succeed(f"curl -s -o /dev/null -w '%{{http_code}}' {api}/nope") == "404"

      with subtest("registering"):
          assert register("Ann", "vm-test-invite") == "200"
          token = json.loads(machine.succeed("cat /tmp/out"))["token"]
          assert register("Bob", "wrong-guess-123") == "403"
          machine.succeed("journalctl -u gebites | grep -q 'Wrong invite code from 127.0.0.1'")
          machine.fail("journalctl -u gebites | grep -q wrong-guess-123")

      def as_server(command):
          # As the server's own user, so SQLite leaves no files it cannot open
          return machine.succeed(
              "systemd-run --quiet --wait --pipe --collect --service-type=exec -p DynamicUser=yes "
              f"-p User=gebites -p Group=gebites -p StateDirectory=gebites {command}"
          )

      with subtest("polar"):
          auth = f"-H 'Authorization: Bearer {token}'"
          state = json.loads(machine.succeed(f"curl -sf {auth} {api}/me/polar"))
          assert state["offered"] and not state["connected"], state
          connect = machine.succeed(
              f"curl -sf {auth} -H 'Content-Type: application/json' -d '{{\"acceptedConsent\":true}}' "
              f"{api}/me/polar/connect"
          )
          url = json.loads(connect)["authorizationUrl"]
          assert url.startswith("https://flow.polar.com/oauth2/authorization?"), url
          assert "client_id=vm-test-client" in url, url
          assert "redirect_uri=https%3A%2F%2Fgebites.test%2Fapi%2Fv1%2Fpolar%2Fcallback" in url, url
          # An unknown state sends the browser back to the web app
          headers = machine.succeed(f"curl -s -D - -o /dev/null '{api}/polar/callback?code=bogus&state=bogus'")
          assert headers.startswith("HTTP/1.1 302"), headers
          location = [h for h in headers.splitlines() if h.lower().startswith("location:")][0].strip()
          assert location.endswith("/#polar=expired"), location
          # Polar's notices: a bad signature is refused, a good one taken
          as_server("${pkgs.sqlite}/bin/sqlite3 /var/lib/gebites/gebites.db \"$(${sealWebhook})\"")
          notice = '{"event":"EXERCISE","user_id":1,"entity_id":"x","timestamp":"2026-12-14T10:00:00Z"}'
          machine.succeed(f"printf %s '{notice}' > /tmp/notice")
          def deliver(signature):
              return machine.succeed(
                  "curl -s -o /dev/null -w '%{http_code}' -H 'Polar-Webhook-Event: EXERCISE' "
                  f"-H 'Polar-Webhook-Signature: {signature}' --data-binary @/tmp/notice {api}/polar/webhook"
              )
          assert deliver("00" * 32) == "401"
          good = machine.succeed("openssl dgst -sha256 -hmac ${webhookSecret} -r /tmp/notice | cut -d' ' -f1").strip()
          assert deliver(good) == "200"
          tables = as_server("${pkgs.sqlite}/bin/sqlite3 /var/lib/gebites/gebites.db .tables")
          assert "polar_links" in tables, tables
          machine.succeed("journalctl -u gebites | grep -q 'polar=on, publicUrl=https://gebites.test, webhook=false'")
          for secret in ["${clientSecret}", "${sealSecret}", "${webhookSecret}"]:
              machine.fail(f"journalctl -u gebites | grep -q {secret}")

      with subtest("push"):
          # On with the https public address: the key the browsers subscribe with
          key = json.loads(machine.succeed(f"curl -sf {api}/push/key"))["publicKey"]
          assert len(key) == 87, key
          machine.succeed("journalctl -u gebites | grep -q 'push=on'")

      with subtest("backups rotate"):
          machine.succeed("mkdir -p /var/lib/gebites/feedback/2026-12-07-r1 /var/lib/gebites/feedback/.tmp-r2")
          for _ in range(3):
              machine.succeed("systemctl start gebites-backup.service")
              machine.succeed("sleep 1")
          assert machine.succeed("ls /var/backup/gebites | grep -c '^gebites-.*\\.db$'").strip() == "2"
          newest = machine.succeed("ls /var/backup/gebites/gebites-*.db | sort | tail -n 1").strip()
          assert machine.succeed(f"sqlite3 {newest} 'SELECT name FROM players'").strip() == "Ann"
          machine.succeed("test ! -e /var/lib/gebites/backup.db.tmp")
          machine.succeed("test -d /var/backup/gebites/feedback/2026-12-07-r1")
          machine.fail("test -e /var/backup/gebites/feedback/.tmp-r2")
      with subtest("admin"):
          machine.fail("gebites-admin players")
          machine.succeed("systemctl stop gebites.service")
          machine.succeed("gebites-admin rename Ann Anna")
          assert "Anna" in machine.succeed("gebites-admin players")
          machine.succeed("systemctl start gebites.service")
          machine.wait_for_open_port(8473)
          players = machine.succeed(f"curl -sf -H 'Authorization: Bearer {token}' {api}/players")
          assert json.loads(players)[0]["name"] == "Anna", players

      print(machine.succeed("systemd-analyze security gebites.service | tail -n 1"))
    '';
  }
