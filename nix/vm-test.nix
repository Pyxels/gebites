# A NixOS VM with the module: the server starts within its sandbox and serves the web app, registers a player, logs a wrong invite code
# without the code, makes a backup, and the admin command renames a player while the server is stopped
{
  self,
  pkgs,
}:
pkgs.testers.runNixOSTest {
  name = "gebites";
  nodes.machine = {
    imports = [self.nixosModules.default];
    environment.etc."gebites-invite".text = "vm-test-invite";
    environment.systemPackages = [pkgs.curl pkgs.sqlite];
    services.gebites = {
      enable = true;
      inviteCodeFile = "/etc/gebites-invite";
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
