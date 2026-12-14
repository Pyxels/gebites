# gebites

A running game for friends on Android. Every loop you run becomes land on a
shared map, taken from whoever held it before. Land earns points for as long as
you hold it, and each month is a season with its own leaderboard.

> [!NOTE]
> gebites is a personal project, made for a small group of friends. It works
> for us, but it might contain hard-coded things that do not fit your group:
>
> - Seasons are calendar months in German time (Europe/Berlin).
> - The app is in English only.
> - Map tiles come from [OpenFreeMap](https://openfreemap.org); with nothing
>   to show yet, the map starts over Germany.
> - The release APK is built for arm64-v8a and armeabi-v7a only.
> - The update notice links to the GitHub releases of this repository.
> - The game rules are fixed in code: imported runs must have ended in the
>   last 24 hours, a month is final 48 hours after it ends, a loop closes
>   within about 50 m and land scores 1 point per hectare per day.
>
> Forks are welcome to change any of them.

<p align="center">
  <img src="docs/screenshots/map.png" width="200" alt="The map: land of three players in their colours, with badges, striped land shared by Bob and Cleo, a dashed outline of land you lost, and the standings strip on top">
  <img src="docs/screenshots/land-story.png" width="200" alt="Tapped land with its story: Bob holds it since December 4 with a run of 34.9 ha, you held it before">
  <img src="docs/screenshots/history.png" width="200" alt="History: the map and standings as they were on December 3, with the time slider">
  <img src="docs/screenshots/standings.png" width="200" alt="Standings of December 2026: points and land per player">
  <img src="docs/screenshots/run.png" width="200" alt="Recording a run: distance, time, and a closed loop with the message Loop closed +9.57 ha">
  <img src="docs/screenshots/run-detail.png" width="200" alt="Detail of a run: 9.57 ha claimed, 2.36 km, pace, and 2.69 ha taken from Cleo">
  <img src="docs/screenshots/legend.png" width="200" alt="How it works: the legend of the map, explaining badges, shared land, lost land, tapped land and land waiting to upload">
</p>

- [Playing](#playing)
- [Hosting a server](#hosting-a-server)
- [Development](#development)

## Playing

### The rules

- A run is a GPS track, recorded in the app or imported.
- A loop closes when you come back to within about 50 m of your own track. The
  land inside is yours, whoever held it before. Tiny loops (under 0.1 ha) do
  not count.
- Land stays yours until someone else runs a loop around it.
- You score 1 point per hectare per day you hold it, counted every minute.
- Each calendar month (German time, Europe/Berlin) is a season: points start at 0, land stays.
- A month is final 48 hours after it ends. Until then disputes, joins and
  deleted runs of that month still change its standings, which show as
  "provisional"; after that nothing changes them.
- Land is claimed when the run is saved and synced, not while you run. If two
  runs overlap, the one synced later wins. Imported runs must have ended less
  than 24 hours ago.
- Runs of different players run together, or on the same course within a few
  hours, share the land where their loops overlap: every runner owns it and
  scores it fully. Any of them can say "we didn't run together" within 24
  hours; then both runs count as run alone.

There is one world: everybody on the server sees everybody's land. On foot
only, by honour system.

### Install

Download `gebites-<version>.apk` from the GitHub releases of this repository on
an Android 10 (or newer) phone and open it. Android asks you to allow "install
unknown apps" for the browser or file manager once. Updates install over the
old version the same way; your runs and account stay.

The app asks the server for its version when it starts, when it comes on
screen and with the sync at most every 15 minutes.
When the server runs a newer release, the map shows "gebites 0.5.0 is
available" with **Download** (the latest release on GitHub) and **Later**,
which hides it until the next release. When the server no longer serves your
version, **Update required** covers the app and nothing syncs until you
install the update. A run you are recording can still be finished: it stays on
the phone and uploads after the update.

### First start

1. Enter the server address you got from whoever hosts it, like
   `run.example.org` (`https://` is added when missing).
2. Pick a name (1 to 16 characters, unique on the server) and a colour
   (colours may repeat; borders and initials keep owners apart). The app
   suggests the colour fewest players use. **Change colour** in the settings
   changes it later; the chips there show the initials of who uses which
   colour.
3. Enter the invite code, also from your host.

Each field says what goes into it, and a problem (an address that cannot be
reached, a wrong code, a taken name) shows in plain words under its field.

Until you have joined, the app only learns that the address is a gebites
server and how many players use each colour: the player list, the map and
the standings need an account.

There is no password: the account lives on this phone. Losing the phone (or
uninstalling the app) loses the account; the land stays on the map under your
old name.

### The map

The map shows everyone's land in their colour, with a badge per owner. Badges
never cover each other: where they would, yours win, then the largest land.
Zoomed out, small land shows without a badge. From street level faint streets
show over the land, and closer in the names of the main streets. Your own
tracks and the land of runs not uploaded yet are drawn in your colour. The
app is upright only (portrait). The strip of standings at the top opens the
full standings with a tap on any card. Above this month's rows a graph shows
everyone's points since the 1st, a line per player in their colour with the
name at its end (yours thicker); touch or drag on it to read everyone's points
at that time. You are "You" everywhere, in your
colour: your card in the strip and the standings, your badges on the map and
in the land story.

A message of the moment ("Loop closed", "Bob took 1.2 ha from you") always
shows under the strip. The other notices (an update, a missing permission, join
requests, newest first, and last month's wrap-up) show one at a time, the most
important first; "+2" unfolds the others.

Until you first claim land (a run without a loop does not count), the last of
them is a first card, shown once the app has synced: run a closed
loop to claim the land inside it (every hectare scores one point per day), or
import a recent run, with a link to **How it works**. That page (also behind
a tap on the season pill and in the settings) explains loops and taking land,
points and seasons, running together, and shows a legend of the map: land
with its badge, striped shared land, the dashed outline of land lost lately,
the outline of tapped land and the dashed land of runs waiting to upload. It
also covers the land story, history, deleting runs and imports.

In the first 48 hours of a month a "November provisional" pill next to the
season says last month can still change; a tap opens its standings. Once it is
final, the map shows its wrap-up once: the top three, your rank, points and
land at month end, and the biggest single claim. **Standings** (or a tap on the
card) opens that month in the standings, **Close** puts it away; either way it
does not come back. It only shows to players who scored that month.
"Bob took 1.2 ha from you" can be tapped: the map moves to the land you lost.

The first time, the map shows your last run; without one all the land there
is (when it spreads wider than a city, the land nearest to you), or where your
phone last was. After that it frames a run only when a newer one comes, and
otherwise stays where you left it, also after the app was closed. Street names
work offline: their font ships with the app.

Tap land for its story: who holds it and since when, the run that took it and
the land it claimed (**Open run** shows the detail of a run from this phone),
and the earlier holders; the outline marks that run's land still held there.
Holdings of a few minutes that only became a joint holding right after (two
uploads close together) are not listed. Tapping empty map, the cross or Back
closes it. Land you lost in the last 7 days shows as a faint dashed outline in your
colour.

Tap a player's badge on the map (or their row in the standings, yours too)
for their player view: all the land they hold, shared land included, stays
bright while the rest steps back, the map frames it, and a card shows their
rank, points and land, and their runs that claimed land, newest first, with
the land each claimed, whom it took land from and with whom it is shared, and
the runs of others that took land from them. Tap a run to frame all its land
and see it as in a run's detail: all the land it claimed (with its closing by
hand), even where others took it since, stands out in their colour while all
other land steps back and your own runs, pending and lost land hide. Tap a loss
to frame the run that took it and outline what it took. The run's whole track
shows over it in its runner's colour, as it was run; it is loaded from the
server when tapped (offline, only the land shows). The badge of shared land
opens the land story as before. The cross, tapping the map
elsewhere or Back closes it.

Landmarks (named places such as a church or a windmill) show as round markers
with their icon, in the color of whoever holds them: whoever's land is nearest,
within 25 m (land around the point counts as 0 m; on a tie the newer land
wins). The first owner's color for shared land, as on the badge; grey while
nobody does. They always
show, above the land and the badges, which make room for them; zoomed out they
get smaller. Tap one for its card: its name, who proposed it, who holds it
since when (since the run that made their land the nearest, or since the
landmark was approved if they held it already) and the bonus: +20 ha while held. The cross,
tapping the map elsewhere or Back closes it.

To propose a landmark, long press the map where it should go (with no card
open), or tap **Propose a landmark** on a landmark's card. A pin stands in the
middle of the map; move the map under it, or tap the location button to go to
where you are. The landmarks and other pending proposals (hollow markers) show
with a faint 300 m circle each: a new one must keep out of them. Where the
spot is free the pin is blue; where not it is grey and says why ("Too close to
Westertoren"). **Place here** opens a sheet for the name (1 to 40 characters)
and the icon; **Propose** sends it. Two other players must approve it within 7
days; then whoever's land is nearest, within 25 m, scores +20 ha. You can have 3
proposals waiting at a time. Proposing needs a connection: without an answer
the sheet stays open with the name and icon as sent, and **Retry** sends the
same proposal again (it never counts twice).

**Landmarks** above your land on the map opens the Landmarks screen; a small
number on it counts the proposals that wait for your vote. There, under
"Needs your vote", each proposal shows with a small map of the spot, who
proposed it, the days left and its approvals so far; tap **Approve** or
**Reject**. Your vote shows at once and you can change it while the proposal
waits. The second approval makes it a landmark right away ("Approved! It now
counts for whoever's land is nearest."). Below are all landmarks (yours
first, then the nearest; tap one to see it on the map with its card), your
own proposals (waiting, then those expired in the last 30 days, greyed out),
and **Propose**, which goes back to the map to pick a spot. Voting needs a
connection, like proposing.

Not sure where a proposed spot is? Tap its small map (or the row of a proposal
you voted on, or of one of yours that waits) to see it on the map itself: the
spot shows under a hollow marker, about 400 m of the neighbourhood around it,
and you can move and zoom the map as usual. The card at the bottom has the same
facts and, for a proposal of somebody else, **Approve** and **Reject**; once
your vote is taken you are back in the list. The cross or Back returns to the
list too.

### History

**History** next to the season on the map shows the map as it was at any
past moment: drag the time slider (it spans all seasons, with a mark at each
month) and the land, the badges, the landmarks (those approved by then, in the
color of who held them then) and the standings change to that minute; the
date and time show in large type. The standings list only who had land or
points then (and you). Letting go near a claim lands on it. Each claim is a
dot on the slider in its runner's color; claims too close to tell apart share
one dot (in ink when they are of different players), and a ring marks a claim
that took land from you. The buttons beside the slider jump to the previous or
next claim. The claim reached by them, a drag or Play is outlined on the map
in its runner's color for a moment. **Play** moves one day per second and
stops at now. The History pill stays in its place, filled
while history is open; tapping it again, **Back to now** (**Close** when
already at now) or Back returns to the live map. Tap land there for its story up to that moment. Disputes and
deleted runs count from the start, as they do for points.

### Running

- **Run** starts a recording. The first time the app asks for notifications
  (see Notifications), then for precise location. Keep the phone with you;
  the screen may be off.
- Before the first run, and again (at most once a day) while battery
  optimisation is on or background use is restricted, the app explains why
  Android may stop a run with the screen off. "Allow running in the
  background" opens the system's one-tap prompt to turn battery optimisation
  off; the battery settings and
  [dontkillmyapp.com](https://dontkillmyapp.com) (steps for your phone) are
  linked too. "Don't show again" turns it off. The app's settings (the gear in
  the standings) always show whether battery optimisation is on and background
  use is restricted, with the same button and links.
- If Android stops the app anyway, the run is kept. Opening the app resumes
  it, and while a run records a background check every 15 minutes (it needs
  no network) posts "Run interrupted: tap to resume" when it finds such a run.
  Opened more than 30 minutes after the run's last fix, the app asks first
  instead of recording on from wherever you are by then: Continue, for a run
  that is still going on (the way since then counts as a straight line), or
  Finish run, which ends the run at its last fix. A finished run is saved like
  a stopped one, so one with fewer than 2 points is dropped as too short.
  When the phone's storage will not take the run's points, the Run screen says
  so: the run records on and is saved on Stop, but closing the app before that
  loses the recent points. The Run screen says "GPS lost" with the time since the
  last fix once none came for 10 seconds (also after a pause, as long as fixes
  came during it); the recording notification says so too, and "Location off"
  when location is switched off.
- **Pause** stops recording while you wait at a light or take a break; GPS stays
  on. **Resume** goes on from wherever you are. Resumed within about 50 m of
  where you paused, loops close across the pause as if there was none;
  resumed farther away, no loop closes across it. The way between pause and
  resume is not counted.
- Loops you close show dashed on your screen while you run. Each one buzzes
  the phone briefly (at most once in 2 seconds, and like a notification, so
  silent mode and Do not disturb keep it quiet) and shows "Loop closed +4.99 ha"
  (the land it added).
- **Stop** saves the run and shows the summary: the land you gained and whom
  you took it from. The land is claimed once the run is synced; without a
  network the run waits and uploads later by itself.

### Running together

The server spots runs that belong together, with no tagging: two players ran
together (the runs overlap in time for at least half of the shorter one, and
the tracks stay within about 30 m of each other for 80 % of that time), or ran
the same course (started within 3 hours of each other, each track lies 90 %
within about 30 m of the other). Both runs must have been synced within 24
hours of each other and both must close a loop. A third runner joins the
group.

- Where the loops overlap the land is co-owned: it shows striped in the
  owners' colours with a combined badge ("You+B"), and every co-owner gets the
  full points for it. Land only one of you ran around stays that runner's.
- Co-ownership starts when the later run syncs.
- Others take shared land as usual. A later solo run of one partner takes it
  from the others.
- Not together after all? "We didn't run together" in the run summary, the
  run's detail or on the "Shared with ..." notification, within 24 hours
  (and not once the month of the run is final); the
  first run of a group has one per partner ("Not with Bob"). Both runs then
  count as run alone from the start: the later one keeps the overlap (the app
  names who when it is one runner, "Cleo keeps the overlap"), and the points
  are counted again.
  This also means two rivals running the same loop an hour apart share it,
  until the later one disputes.
- Ran together but the server did not notice (one track was poor, say)? In
  the run summary or the run's detail, "Ran with someone?" lists runs of others
  synced within 24 hours of yours whose land overlaps it, while the later of
  the two is less than 24 hours old (it is not offered for a run already
  shared, runs already shared with others are not listed, and after "We
  didn't run together" the partner you said it to is not listed). Pick
  one and that runner is asked ("Ann says you ran together"), on the map and
  by notification. If they accept within 24 hours, and the later run is still
  less than 24 hours old, both runs count as run together from the later sync
  on, even after a dispute. A declined request cannot be sent again, but the
  one who declined can still ask. Either of you can dispute it within 24
  hours of the acceptance.

### Deleting a run

**My runs** (in the settings) lists the runs on this phone,
newest first, with their date, distance, land, source, whether they are
uploaded and with whom they are shared ("with Ann"). Open a run for its
detail; **Delete** there (it asks first) removes a run that should not count, such as a bike ride
an automation imported by mistake: within 7 days of its upload, and only
until its month is final (48 hours after the month ends). It is final and counts from the start,
as if the run never happened: land it took goes back to whoever held it, the
points are counted again, and runs that shared land with it as the first of
their group count as run alone. Deleting an uploaded run needs a connection;
a run not uploaded yet is just removed. Uploading the run again does nothing,
and its GPX file, Health Connect session or Garmin activity comes back only
when you import it again by hand: the app asks first, and it becomes a new
run that claims its land as of now (within the 24 hours an import has). A
run deleted on another phone of yours goes from this one too, with the next
sync.

Tap a run in My runs for its detail: its track and the land it claimed on the
map, with its numbers, source and status ("Waiting for upload", "Uploaded",
or why the server did not accept it) and Delete. The map shows the
tracks of uploaded runs only.

Poor GPS fixes (worse than 30 m), jumps faster than 43 km/h and standing still
are filtered out. "Waiting for GPS" shows until the first good fix. A gap
between fixes (a tunnel, or the app stopped) is bridged by a straight line
when it could have been run; a gap of more than 30 seconds that would need
more than 7 m/s (25 km/h) on average, such as a tram ride, splits the track
like a pause, so no loop closes across it and it is not counted.

### Importing

**Import** on the map takes runs recorded elsewhere, as long as they ended in
the last 24 hours:

- **GPX file**: any GPX export (OsmAnd, watches, other running apps). Track
  segments count as pauses.
- **Health Connect**: lists your runs, walks and hikes of the last 24 hours;
  each route is read only when you pick it and allow it. A gap of more than
  two minutes in a route counts as a pause.

Before saving, the app asks when the run looks like a ride ("This looks like a
ride (23 km/h). Import anyway?", from a median moving speed above about
20 km/h, pauses left out) or covers the same time as a run already on the
phone (at least half of the shorter one): **Import** goes on, **Cancel** saves
nothing.

Some apps write their sessions to Health Connect without the route (Garmin
Connect does): the app says so, and to export the activity as GPX in that app
and import the file instead.

Importing the same file or session again does nothing new: it opens the run's
detail, marked "Already imported". One you deleted asks first whether to
import it again, as a new run.

#### Garmin Connect

With your own Garmin key, runs, walks and hikes come in from Garmin Connect by
themselves. It is off until you add a key:

1. In Garmin Connect on the web, open Settings, Personal API Key
   (<https://connect.garmin.com/app/settings/personalApiToken>) and create a
   key. Garmin shows it once; it expires after 30 to 365 days, as you choose,
   and Garmin emails you a week before.
2. In gebites, open Settings, Garmin Connect, **Add key**, paste the key and
   **Save**. Garmin checks it once; a refused key is not stored.

The app then asks Garmin for your new activities when it comes on screen (at
most every 10 minutes), in the background about every 15 minutes, and on
**Check now**; never while a run records. Each new running, walking or
hiking activity with GPS that ended less than 24 hours ago is downloaded
once, saved as a run with the source "Garmin" and uploaded like any import.
Timer stops on the watch (auto-pause) count as pauses.
Treadmill and other indoor activities, rides and all other types are left
alone. In the background a notification says "Garmin run imported" with the
distance (channel "Garmin imports"); a tap opens the run.

An activity that looks like a ride, or that a run already on the phone covers
at least half of (the watch and the phone recorded the same run), is not
imported. A short run on the phone inside a long one on the watch (you
started the phone and stopped it again, or its recording died early) does not
count: the watch's run is imported, at worst next to the phone's. The Import
screen's Garmin card lists a skipped activity with the reason and **Import
anyway**, while it is less than 24 hours old. When the skip happens in the
background, a notification on the same channel says "Garmin run skipped" with
the reason and until when you can still import it; a tap opens the Import
screen. The card also lists the imported activities (a tap opens the run) and
those without GPS or too old. A deleted Garmin run is not imported by the
checks; its row has **Import again** (asking first) while it is less than 24
hours old.

The settings show when Garmin was last checked and how many activities were
imported and skipped, or what is wrong: the key expired or was deleted (add a
new one), Garmin is busy (the app waits and tries again later), or there is
no connection. **Remove key** deletes the key from the phone; imported runs
stay.

The key and Garmin's token stay on the phone, sealed with a key in Android's
keystore, and go only to Garmin: never to the gebites server, a backup or a
feedback report. The tracks go to your gebites server like any import.
Garmin's Personal API is for your own use with your own data: read Garmin's
terms when you create the key, and do not share it.

Without the Android app (the web app on an iPhone or a computer), the server
can fetch your Garmin runs instead, if your host switched that on (see
Garmin on the server under Hosting). The key then goes to the server: that
shares it with your host, which Garmin's terms do not allow, and Garmin may
revoke the key or suspend your API access; the web app says so before it takes
the key. The server checks every 30 minutes, every hour (the default) or every
3 hours, and on Check now, and imports as the app does. Your key is in one
place only: while the server holds it, the app offers no key of its own, and
while a phone holds one, the server takes none. Removing it in either place
frees the choice.

### Notifications

While the app is on screen it syncs every minute; when that fails (offline,
the server down) the map's chip says "Sync failed · retrying" and the app
waits longer between tries, up to five minutes, and tries again at once when
the network comes back or the app comes on screen. A run the server answers
with an error (not a refusal for good) while the rest of the sync works shows
as "Upload failed (500) · retrying later" in My runs: it is sent again a
minute later, then after twice as long each time that happens, up to an hour.
A tap on the chip or a pull on the leaderboard tries it at once. Without an
account there is no background sync.

The app asks whether it may send notifications once: at your first **Run**
(before the location question; the run shows a notification and warns you if
recording stops), or, if you import before you ever run, when your first land
shows on the map. A short note says what it would tell you, then Android asks.
Either answer is final and the run starts either way; Android's settings
change it later. Without the permission nothing below is posted (the
recording notification shows only in Android's list of running apps).

The app syncs in the background about every 15 minutes and tells you when
someone takes your land ("Ann took 3.20 ha from you", or "Ann and Bob took
..." for runners who ran together). Run a loop around it to take it back.

When a run of others is found to be run together with yours, it says "Shared
with Bob" (also while the app is open), with a button for "We didn't run
together". It also tells you when someone says you ran together, with
Accept and Decline, and when someone accepts your request.

When another player proposes a landmark, it says "Lena proposed Westertoren"
once; a tap opens the Landmarks screen to vote. Proposals from before you
joined, and those that come in while the app is on screen, only show in the
number on the Landmarks button.

Once a month is final, the background sync says "November is final" with
your rank and points, once: only if you scored that month, only from a sync
made after it became final and within a day of that, and not when the wrap-up
was already on the map with the app open. A tap opens that month's standings. It has
its own channel, "Season results", to turn off in Android's settings.

All players should update the app together with the server: older apps do not
know shared land and show the later runner owning it.

### Feedback

**Feedback mode** (a switch in the settings) is off by default. While it is
on, every screen has a **Feedback** button. It opens a sheet for a bug, an
idea or anything else, with your words and a picture of the screen (dialogs
are not in it), on which you can mark things in magenta. **Include my current
run** (off by default) adds the run being recorded, or else your last run: it
holds the places you ran. Every report also holds the app version, the phone
model, the screen, your last 50 screens and actions (never what you typed),
the sync and run state, and your player name.

Reports wait on the phone (at most 10) and go to the server with the next
sync, at most 20 a day. Switching the mode off keeps reports that wait; they
are still sent.

### Not supported

Runs near the poles (beyond 85°) or across the antimeridian, and runs spanning
more than about 100 km.

## Hosting a server

The server is a small Kotlin (Ktor) service with an SQLite database. It is the
one place that decides who owns what. The flake exports it as a package and a
NixOS module (Linux, x86_64 and aarch64).

### NixOS

Add the flake as an input, pinned to a release tag, and import the module:

```nix
{
  # A release tag, not master: master may hold changes no app release speaks yet
  inputs.gebites.url = "github:<owner>/gebites/v0.2.0";

  outputs = {nixpkgs, gebites, ...}: {
    nixosConfigurations.myhost = nixpkgs.lib.nixosSystem {
      modules = [
        gebites.nixosModules.default
        ./configuration.nix
      ];
    };
  };
}
```

```nix
# configuration.nix
{
  services.gebites = {
    enable = true;
    # A file holding the invite code, e.g. an agenix or sops secret; it may be readable by root only
    inviteCodeFile = "/run/secrets/gebites-invite";
    port = 8473; # the default; listens on 127.0.0.1
  };
}
```

To update, change the tag to the next release (see its changelog) and run
`nix flake update gebites`. Update the server together with or before the
apps: the server tells older apps to update when a release needs it (see App
updates).

Pick a long random invite code (`openssl rand -base64 24`) and share it with
your friends; the server refuses to start with one shorter than 8 characters.
Wrong codes are rate limited per client (an IPv4 address or an IPv6 /64): 10
in 10 minutes. Behind a reverse proxy this needs the proxy among
`trustedProxies` (see below), else all clients share one limit. On top, after
100 wrong codes in an hour from anywhere nobody can join until the hour has
passed. Each wrong code is logged with the client's address (never the code):
`journalctl -u gebites | grep 'Wrong invite'`.

The service runs as a dynamic user in a systemd sandbox, with a heap of
`maxHeap` (default `512m`) and a hard limit of `memoryMax` (default `1G`); out
of memory it exits and systemd restarts it. Its system call filter is tested
on x86_64; on a first deploy on aarch64, swap it for a log for a while
(`systemd.services.gebites.serviceConfig` with `SystemCallFilter =
lib.mkForce [];` and `SystemCallLog = "~@system-service";`) and check
`journalctl -k` for calls the filter would deny.

### Reverse proxy and TLS

Release builds of the app only talk https, so the server needs a reverse proxy
with TLS. Run uploads can be up to 16 MiB and the web app's GPX files up to
20 MiB: raise the proxy's body limit (nginx defaults to 1 MB, which cuts long
runs off).

Either way the proxy needs ports 80 (certificates) and 443 open:

```nix
networking.firewall.allowedTCPPorts = [80 443];
```

Caddy (certificates come by themselves; no body limit by default):

```nix
services.caddy = {
  enable = true;
  virtualHosts."gebites.example.org".extraConfig = ''
    reverse_proxy 127.0.0.1:8473
  '';
};
```

Caddy sets X-Forwarded-For to the client's address by default (dropping what
clients send). The server believes that header only from
`services.gebites.trustedProxies` (default `127.0.0.1` and `::1`, a proxy on
the same host), so wrong invite codes are limited per client, not for
everybody at once. A proxy on another machine: add its address, else every
client counts as the proxy and shares its limit.

nginx:

```nix
security.acme = {
  acceptTerms = true;
  defaults.email = "you@example.org";
};
services.nginx = {
  enable = true;
  virtualHosts."gebites.example.org" = {
    enableACME = true;
    forceSSL = true;
    extraConfig = "client_max_body_size 20m;";
    locations."/" = {
      proxyPass = "http://127.0.0.1:8473";
      # Sends X-Forwarded-For $proxy_add_x_forwarded_for, among others
      recommendedProxySettings = true;
    };
  };
};
```

Players then enter `https://gebites.example.org` on first start. Check the
server with `curl https://gebites.example.org/health`.

### Garmin on the server

For players without the Android app the server can fetch their Garmin runs
with their own Garmin Personal API key (concept rules 26 to 29). It is off
unless you give the server a secret, which seals the keys in the database:

```sh
openssl rand -base64 32 > /run/secrets/gebites-garmin # or an agenix or sops secret
```

```nix
services.gebites.garmin.secretFile = "/run/secrets/gebites-garmin";
```

The secret (at least 32 characters) is read through systemd credentials, like
the invite code, so it may be readable by root only. Each key is sealed with
AES-256-GCM under a key derived from the secret and bound to its player; the
token Garmin gives for it lives only in memory. Neither is ever logged or sent
back to a device. Keep the secret: without it (or with another one) the
stored keys no longer open, their players see that Garmin refused the key and
have to add it again. A player's key and its state go when they remove it or
are removed (`gebites-admin remove`). Players who keep their key on their
Android phone are not affected: that key never reaches the server.

The server checks one player at a time, at each player's interval, and backs
off on Garmin's rate limits and errors as the app does
(`journalctl -u gebites | grep Garmin`). Without the module, set
`GEBITES_GARMIN_SECRET_FILE` (or the systemd credential `garmin-secret`).

### State and backups

Everything lives in `/var/lib/gebites/gebites.db` (SQLite in WAL mode; the
service runs as a dynamic user, so the directory is a link into
`/var/lib/private/gebites`). The claims and link events (disputes and joins of
shared runs, deleted runs) tables are append-only; the map and all scores are
replayed from them at start. A deleted run keeps its row, marked deleted.

Server updates migrate the database by themselves. Before a migration the
server copies the database beside itself, to
`gebites.db.before-v<new>-from-v<old>`, and keeps the copy; remove it once the
new version runs well. An older server refuses to open a database written by a
newer one, so going back to a release from before a migration (0.2.0 or older
after the schema 7 migration) means restoring its copy, e.g.
`gebites.db.before-v7-from-v6`, the way a backup is restored (below).

If the server cannot read a row of the database at start, it logs which one
(`journalctl -u gebites`: "Cannot start: Claim seq 42 ...") and stays stopped
instead of restarting over and over. Fix the row with `sqlite3` (server
stopped, copy the database first) or restore a backup.

### Backups

The module makes the backups:

```nix
services.gebites.backup = {
  enable = true;
  directory = "/var/backup/gebites"; # the default, readable by root only
  schedule = "daily"; # the default, a systemd OnCalendar event
  keep = 14; # the default: the 14 newest copies stay
};
```

Each run (the `gebites-backup` timer; `systemctl start gebites-backup` for one
now) writes `gebites-<time>.db`, a consistent copy taken with SQLite's
`VACUUM INTO` while the server runs, and copies new feedback reports to
`feedback/` (reports removed on the server stay there). Copy the backup
directory off the machine with your usual backup tool. With Garmin on the
server, the copies hold the players' Garmin keys only sealed: they are of no
use without the Garmin secret, so keep that apart from the backups.

Without the module, `sqlite3 gebites.db "VACUUM INTO '/path/to/copy.db'"` (or
`.backup`) is safe while the server runs; run it as the server's user, so
SQLite leaves no files the server cannot open.

To restore a copy:

```sh
sudo systemctl stop gebites
d=/var/lib/private/gebites
sudo mkdir -p /root/gebites-replaced
sudo mv "$d/gebites.db" /root/gebites-replaced/
# A stopped server leaves no -wal and -shm; any left belong to the replaced database
sudo rm -f "$d/gebites.db-wal" "$d/gebites.db-shm"
sudo install -m 0600 /var/backup/gebites/gebites-<time>.db "$d/gebites.db"
sudo chown --reference="$d" "$d/gebites.db"
sudo systemctl start gebites
```

What happened after the copy is lost. Phones that synced since then still
hold those runs and claims: the app does not reload the map from the server,
so they show stale land until their app data is cleared and the player joins
again with a handover (see Admin).

### Admin

Account chores run as `sudo gebites-admin <command>` (installed by the module)
while the server is stopped: the server reads the database only at start, and
the command refuses to run beside it. A player is given by id or by name.

Players add devices themselves: a signed-in phone or web app shows a one-time
code under Settings, Devices, "Add a device", and another device joins with it
as the same player (no invite code; wrong codes count as wrong invite codes).
Any device of a player signs any other out there too. The admin is needed
only for a player without a signed-in device (handover) or to sign every
device out at once.

```sh
sudo systemctl stop gebites
sudo gebites-admin players                 # id, name, colour, tokens, runs
sudo gebites-admin devices Ann             # Ann's devices: id, name, joined, last seen
sudo gebites-admin rename Ann Anna         # same rules as in the app
sudo gebites-admin revoke-tokens Ann       # signs every device of Ann out
sudo gebites-admin handover Ann 2          # prints a code for Ann's new phone, valid 2 hours
sudo gebites-admin remove Ann              # signs Ann out and deletes all her runs
sudo systemctl start gebites
```

- Rename: the phones show the new name with their next sync.
- Revoke tokens: the server keeps only SHA-256 hashes of the tokens, so tokens
  cannot be read back, only revoked. A revoked device gets "signed out" errors
  and cannot sync any more. Its open pairing codes are deleted with it.
- New phone without a signed-in device (lost or reset): `handover` prints a
  one-time code (10 characters; the server stores only its hash). A player
  who still has a signed-in device adds the new one with "Add a device"
  instead. Give the code to the player privately. On the new phone
  they join with the same name and this code in the invite code field, within
  the given hours (default 1, at most 72) and once; the colour stays as before.
  The new phone then gets the player with all its land and points. The
  ordinary invite code with a taken name never does, and a wrong handover code
  counts as a wrong invite code. The old phone stays signed in; for a lost phone run
  `revoke-tokens` first, then `handover`. Runs recorded on the old phone that
  never synced stay there.
- Remove: deletes the player's runs as if each was deleted in the app, from the
  start: their land goes back to whoever held it before, and points are
  counted again, past months included (final ones too: the admin is the one
  exception to finality). The player stays in the list with 0
  points (the name stays taken; rename it if needed).

Without NixOS, stop the server and run `GEBITES_DB=/path/to/gebites.db
gebites-server admin <command>` as the server's user.

For a look inside, `sqlite3` works read-only while the server runs, e.g.
`sudo sqlite3 -readonly /var/lib/gebites/gebites.db "SELECT name, count(*) FROM
players JOIN tokens ON tokens.player_id = players.id GROUP BY players.id"`.
Do not change the database with `sqlite3` while the server runs: it would
overwrite or ignore the change.

### Feedback reports

Feedback reports from the app go to `/var/lib/gebites/feedback/`, one
directory per report named `<yyyy-mm-dd>-<id>` (the date in Europe/Berlin):
`report.json` (kind, text, player, device and app details, the trail of the
last screens and actions), and when sent `screen.png`, `marked.png` (the
picture with the player's marks) and `run.json`. Read them with `sudo`, as
the directory is under `/var/lib/private` (dynamic user). They are not in the
database; the module's backup copies them to `feedback/` in the backup
directory. Removing them is safe while the server runs, one at a time
(`sudo rm -r /var/lib/gebites/feedback/<dir>`) or by age (`sudo find
/var/lib/gebites/feedback -mindepth 1 -maxdepth 1 -mtime +90 -exec rm -r {}
+`).

A report is at most 4 MiB, well within the proxy's body limit, and a player
may send 20 in 24 hours. `GEBITES_FEEDBACK_DIR` puts them elsewhere; under
NixOS it must stay inside the state directory.

### App updates

The server tells the app its own version (the release it was built from) and
the oldest app version it serves. Apps older than the server show a notice
they can put off; apps below the oldest version show **Update required** and
stop syncing until updated. By default the oldest version is the oldest app
the server's code still works with, which a release raises when it breaks
older apps. Set it higher to make everybody update, for example after a
release that fixes what apps upload:

```nix
services.gebites.minAppVersion = "0.5.0"; # default null: the server's own default
```

Lowering it again unblocks the older apps with their next sync.

### Without NixOS

`nix build .#server` gives `result/bin/gebites-server`. It reads its settings
from the environment: `GEBITES_HOST` (default `127.0.0.1`), `GEBITES_PORT`
(`8473`), `GEBITES_DB` (`./gebites.db`) and the invite code from
`GEBITES_INVITE_CODE_FILE`, the systemd credential `invite-code` or
`GEBITES_INVITE_CODE`. `GEBITES_TRUSTED_PROXIES` lists the reverse proxies
whose X-Forwarded-For is believed (comma-separated, default `127.0.0.1,::1`,
empty to trust none). `GEBITES_GARMIN_SECRET_FILE` (or the systemd credential
`garmin-secret`) switches Garmin on the server on (see there).
`GEBITES_FEEDBACK_DIR` is where feedback reports go (default: `feedback`
beside the database). `GEBITES_MIN_APP_VERSION` is the
oldest app version served (`major.minor.patch`, default: the server's own, see
App updates); another format stops the server at start. `GEBITES_MAX_HEAP`
is the JVM's largest heap (an `-Xmx` size, default `512m`); out of memory the
server exits (status 3), so run it under a supervisor that restarts it. Exit
status 78 is a refused setting and 65 a database row the server cannot read
(both named in the log); restarting does not help with either.

## Development

### Layout

- `core/`: shared Kotlin logic used by app and server: GPS filter, loop
  detection, territory, scoring, GPX and FIT reading, the wire types.
- `app/`: the Android app (Jetpack Compose, MapLibre with OpenFreeMap tiles,
  platform LocationManager and JobScheduler; no Google Play services).
  `MainViewModel` only wires one controller per feature (navigation, history,
  runs and land story, run session, join and dispute, import, Garmin, first
  start, messages) and combines their states for the screens; the controllers are
  plain classes, unit tested on the JVM.
- `server/`: the Ktor server.
- `nix/`: dev shell, server package, NixOS module, pre-commit hooks.

### Tools

Everything comes from the flake's dev shell (`direnv allow`, or prefix commands
with `nix develop -c`). There is no Gradle wrapper: Gradle comes from nixpkgs
(in Android Studio, use "Gradle from local installation").

`just` lists the recipes:

| Recipe | What it does |
| --- | --- |
| `just check` | The commit gate: `nix flake check` (hooks, server package with its tests, NixOS module), then the Gradle checks |
| `just test` | JVM unit tests of core, server and app |
| `just build` | Debug APK and the server distribution |
| `just install` | Installs the debug APK on the phone connected through adb |
| `just apk` | Release APK (`app/build/outputs/apk/release`) |
| `just run-server` | Local server on `127.0.0.1:8473`, invite code `dev-invite`, database in `.state/` |
| `just server-deps` | Regenerates `nix/server-deps.json` after changing a core or server dependency |

Pre-commit hooks run with `prek run --all-files`. Commits follow Conventional
Commits with a scope; release-please turns them into versions, the changelog
and GitHub releases.

### Against a local server

Debug builds allow plain http. Start the server, forward its port to the phone
and use `http://127.0.0.1:8473` with invite code `dev-invite` on first start:

```sh
just run-server
adb reverse tcp:8473 tcp:8473
just install
```

`-Pgebites.serverUrl=https://...` (or `gebites.serverUrl` in
`~/.gradle/gradle.properties`) prefills the server address on first start.

### Release signing

Phones only install an update signed with the same key as the installed app, so
keep the release key safe. Create it once:

```sh
keytool -genkeypair -keystore gebites-release.jks -alias gebites \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=gebites"
```

For local release builds put four properties into `~/.gradle/gradle.properties`
(never into the repository):

```properties
gebites.keystore=/path/to/gebites-release.jks
gebites.keystore.password=...
gebites.key.alias=gebites
gebites.key.password=...
```

With none of them set, `just apk` signs with the debug key and says so ("Release
APK signed with the debug key"); with only some set, or a key that does not
open, it fails. CI passes `-Pgebites.requireReleaseKey=true` (`just apk` takes
Gradle arguments), so there a missing key fails the build too.

CI builds the release APK when release-please creates a release and attaches it
as `gebites-<tag>.apk`. It needs the repository secrets
`GEBITES_KEYSTORE_BASE64` (`base64 -w0 gebites-release.jks`),
`GEBITES_KEYSTORE_PASSWORD`, `GEBITES_KEY_ALIAS` and `GEBITES_KEY_PASSWORD`, and
optionally the variable `GEBITES_SERVER_URL` to prefill the server address.

The release build is not minified (R8 off).

## License

gebites is free software under the GNU General Public License, version 3 or (at your option) any later version; see
[LICENSE](LICENSE). The parts the app ships keep their own licenses: MapLibre Native for Android and MapLibre Android
Gestures (BSD 2-Clause); AndroidX, the Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, MapLibre
GeoJSON and Turf, OkHttp, Okio, Gson, Guava, Timber and a few annotation libraries (Apache License 2.0); the Checker
Framework qualifiers (MIT); most landmark icons, from Google's Material Symbols (Apache License 2.0); Protocol Buffers
inside the Health Connect client (BSD 3-Clause); the Public Suffix List inside OkHttp (Mozilla Public License 2.0);
the libraries built into MapLibre Native's map library (kdbush, Boost, RapidJSON, FreeType, HarfBuzz and others, under
ISC, BSD, MIT, Boost, FreeType and Apache 2.0 licenses, as MapLibre Native lists them); JTS (dual EPL 2.0 and EDL 1.0,
used under the EDL); the Nunito font and the Noto Sans glyphs of the map labels (both SIL Open Font License 1.1).
Their texts ship in `app/src/main/assets/licenses/` and show in the app under Settings, Open-source licences. Map data
© OpenStreetMap contributors under the ODbL, vector tiles by OpenFreeMap in the OpenMapTiles schema. The server uses
Ktor and SQLite JDBC (Apache License 2.0) and SLF4J (MIT) besides kotlinx and JTS.
