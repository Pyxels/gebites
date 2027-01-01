# gebites concept

Status: concept and design agreed on 2026-12-06. Ready for implementation.

## Idea

A native Android running game for friends. You record a run; every closed loop
you run becomes land you own on a shared map, taken from whoever held it
before. Land earns points for as long as you hold it. Each month is a season
with its own leaderboard.

## Goals

- Make running more fun by turning routes into land on a shared map.
- Reward holding land over time, so both big loops and defending them matter.
- Stay minimal: one core loop (run, claim, watch the map), few screens.
- Low friction: open app, press start, run.

## Non-goals (v1)

- No groups or friend lists: there is one world and everybody in it sees
  everything. It stays friends only by who gets the app.
- No anti-cheat and no privacy features (home zones and the like). Friends trust
  each other.
- No training plans, pace coaching, heart rate, or other fitness tracker features.
- No iOS app, no purchases, no ads. iPhone players use the web app (see Web
  app), which records nothing itself.

## Core rules

1. A run is a GPS track, recorded by the app or imported.
2. A loop closes when the track comes back to within about 50 m of an earlier
   point of the same run. One run can close several loops. Tiny loops from GPS
   jitter (below about 0.1 ha) are ignored. No loop closes across a pause that
   resumes more than about 50 m from where it stopped. Only land at least
   20 m wide is claimed, in pieces of at least 0.1 ha, so a detour out and
   back on the same path leaves no slivers beside the loop (its corners stay;
   the live map shows slivers until the run ends). A run with no land left
   that way closed no loop. The number of loops shown for a run leaves out
   small ones (a detour around a block, a wide turn) that add less than 1 ha
   to it; they still claim their land. A loop too thin to claim counts like
   any other in a run that claimed land elsewhere. A run that closed any loop
   shows at least one.
3. Closing a loop gives you the whole enclosed area. Whatever others held
   inside it is now yours, and so are thin strips its edge leaves next to
   it (rule 33). There is no difference between new and old land.
4. Land stays yours until someone else encircles it, but it earns less as it
   ages unless you run it again (rule 30).
5. Score is land held over time, counted continuously: 1 point per hectare
   (10,000 m2) per day held, accrued to the minute. Below 10 points the score
   shows one decimal, so a fresh claim visibly counts up; ranks follow the
   shown score. No points at all show as "0" and without a rank (a dash in
   its place), so players who have not scored yet do not share one. Aging
   and running together change what land earns (rules 30
   and 31), taking land pays once (rule 32), and holding a landmark adds to
   it (rule 18).
6. A month is a season. At month end everyone starts at 0 points again and the
   land stays as it is. Months follow German time (Europe/Berlin). A season is
   final 48 hours after its end: until then disputes, joins and deletions of
   its runs still change its standings, which show as "provisional"; from then
   on its scores are frozen into the history and any such change to a run of
   it is refused. An event changes a run from its sync on, so the season it
   can change is that run's: a run of the new month stays open whatever
   happens to the last one. Phone and server ask the same rule, and replay
   only applies what the server accepted, so a final season never changes.
7. Claims take effect when the run is saved and synced, not at the moment the
   loop closes. During the run, loops are shown live on your own screen only.
   If two runs overlap, the one saved later wins the overlap.
8. Imported runs claim at import time and must have ended less than 7 days
   before, including runs fetched from Garmin Connect with the player's own
   key or from Polar. Closing an imported run's loop by hand (rule 21) has its own window.
9. On foot only, by honor system. Nothing is enforced in v1.

## Running together

10. Runs by different players are joint when either
    - (a) "together": their time windows overlap by at least half of the
      shorter run, and the tracks are within about 30 m of each other for
      80 % of that overlap; or
    - (b) "same course": they started within 3 hours of each other, and each
      track lies 90 % within about 30 m of the other.

    Only claims synced within 24 hours of each other are matched. The server
    decides, with no tagging. A third runner joins an existing group. Both
    runs must have closed a loop.
11. Where the partners' loops overlap the land is co-owned, and every
    co-owner scores it fully. Each runner's own extra land stays solo,
    except strips of it narrower than 30 m, which are shared (rule 33).
    Co-ownership starts when the later run syncs.
12. Outsiders take shared land as usual. A partner's later solo run takes it
    from the others.
13. Any co-owner can say "we didn't run together" within 24 hours of the
    match, and not once the season of the disputed run is final. That is a
    guard: a link is at most 24 hours younger than its run (rule 14), so its
    24 hours always end before the run's season is final. Both runs then count as solo from the start (the later sync wins
    the overlap), points included. The server lets any runner of a group void
    any member's link; the app offers less: the runner of a later run leaves
    the group (all partners at once), the runner of the group's first run
    sends one partner out at a time. So two rivals running the same loop an
    hour apart share it, and the later one can dispute to restore "later
    wins".
14. If a joint run was not detected, one runner can ask the other ("we ran
    together") for two claims synced within 24 hours of each other whose land
    overlaps, as long as the later one was synced less than 24 hours ago. If
    the other accepts within 24 hours, and the later claim is still less than
    24 hours old then, the runs count as joint from the later sync on, even
    after a dispute. So a request is settled within about 48 hours of the
    later sync. A join changes the later run, so it always lands before that
    run's season is final (rule 6). A run already shared with others cannot
    be pulled into another group this way. Asking again after a "no" is not possible; the
    one who declined can still ask. Likewise the app does not offer the one
    who disputed a link the partner of it again; the other can still ask.
    Either can dispute within 24 hours of the acceptance.

## Deleting runs

15. You can delete a run of yours, for example a bike ride an automation
    imported by mistake, within 7 days of its sync and while its season is
    not final (rule 6: a run of last month can be deleted in the first 48
    hours of the next). Deleting is final and works
    from the start, as if the run never existed: land it took goes back to
    whoever held it, points are counted again, and runs that shared land with
    it as the first of their group count as run alone. A deleted run is never
    matched or joined, and the same run never comes back. An import (GPX
    file, Health Connect session, Garmin activity, Polar exercise) comes back
    only when the
    player imports it again by hand and confirms that it was deleted before;
    it is then a new run that claims as of its upload, within the usual 7
    days after its end (rule 8). A run deleted on another phone is forgotten on this one with the next sync,
    just as if it was deleted here. A run without a claim (no loop) leaves no
    trace in the log, so this phone keeps it.

## Feedback

16. Feedback mode is on by default and switched off on the You screen. While
    it is on, every screen has a Feedback button. A report holds its kind
    (bug, idea, other), the player's words, optionally a picture of the
    screen with marks in magenta, optionally the current or last run, and
    details: app version, device, the screen it was sent from, the last 50
    screen changes and actions (fixed words, never typed text), the sync and
    run state, and the player. Reports wait on the phone and go to the server
    with the next sync, at most 20 per player a day. The server keeps them as
    files for the host. The web app has it too, without the picture: the
    run is the one whose detail is open (when mine) or my last, the device
    its browser, and reports wait in the browser for the next poll.
    Players the host makes feedback admins (an admin command, with the
    server stopped) are told of every report another player sends, one
    notification each: "Bug from Lena" (or "Idea from", "Feedback from")
    with the first 100 characters of the words on one line, grouped on the
    phone under "3 new feedback reports" (of many at once the newest four,
    the rest only counted there; on the web one push each). A tap opens
    the app; the report itself stays on the server, the notification never
    holds its picture, run or details, and the words never show on the
    lock screen. Each report is told once on each device, also while the
    app is on screen, on a channel of its own ("Feedback reports") on the
    phone and as Web Push to the web app, under the player's name of now.
    A new admin is told of the reports from the server's next start on,
    never of the backlog before (the phone once also of those since its
    last look as no admin); reports older than 7 days, or beyond the
    newest 100, are never told.

## Versions

17. The server says its version and the oldest app version it serves
    (`GET /api/v1/version`). The app asks on start, when it comes on screen
    and with the sync at most every 15 minutes. A
    newer server shows a card on the map with Download (the latest GitHub
    release) and Later (nothing more until a newer release). An app below the
    minimum shows "Update required" and does not sync (no uploads, no pulls)
    until updated; the check itself goes on, so a lowered minimum unblocks. A
    run being recorded can still be finished and is saved on the phone; it
    uploads after the update. A server that is older, unreachable or without
    the route says nothing. The minimum defaults to the oldest app the server
    code works with, raised in the code when the wire format breaks; the host
    can set it higher.

46. After an update the app says what changed for the player ("What's new"), a
    few highlights in the player's words, never every change: one title and
    one sentence each, a "Rule change" chip on a changed game rule, and a
    button where there is something to see ("Try it", or "How it works" at
    its section). They are written with the change into
    `app/src/main/assets/whats-new.json`, which the phone and the web app
    share; an entry names the apps it is for. A card on the map ("What's new in
    v0.18.0", with the newest version so it reads as news of the app and not of
    the game, the first title "and 2 more") opens the entries this device has not shown
    yet under their versions, in each changed rules first; closing that list or
    the card's X puts them away, while an entry's button leaves the card there.
    Each device remembers the newest entry it saw. A device without an
    account counts all as seen, so a new player is never told of the past. An
    update without entries shows nothing. The You screen lists every entry under
    its version.

## Landmarks

18. A landmark is a point on the map with a name (1 to 40 characters) and an
    icon from a fixed set shipped with the app (an icon the app does not know
    shows a fallback). Its holder earns a bonus as if they held 20 ha more:
    20 points per day, accrued to the minute like land. Every co-owner of
    co-owned land gets the full bonus, as with the land itself; a landmark
    nobody holds earns nobody anything. A landmark is never moved; changing
    one means a new proposal.
19. Players propose landmarks. A proposal needs yes votes from 2 players
    other than the proposer, who cannot vote. Each player has one vote and may
    change it while the proposal is pending. The second yes vote approves it,
    and it counts from that minute on; the second no vote rejects it, and it
    never counts. Approved or rejected, it is decided and no vote changes it;
    a proposal neither within 7 days of being proposed expires. A new proposal
    must be at least 300 m from every approved landmark and every pending
    proposal, and from the proposer's own proposals that expired in the last
    30 days (others may propose there); a rejected one keeps nobody away. A
    player has at most 3 pending proposals, so a rejected one frees its place
    at once. An approval never lies before the last claim, even when the
    server's clock steps back. The server enforces all of it. A player the
    admin removes loses their pending proposals and their votes on pending
    ones; approved landmarks and rejected proposals stay.
20. A claim whose land comes within 10 m of a landmark's point takes the
    landmark, even when someone else's land covers the point: which side of
    the point a run past it falls on is GPS jitter, not the runner's choice.
    Only claimed land does so, not a detour out and back too thin to claim
    (rule 2).
    The last such claim wins, and its owners (a solo player, or the
    co-owners of co-owned land; for a joint run, those of the part of its
    claim nearest to the point) hold it while they have land within 10 m,
    whatever others claim elsewhere. When no claim holds it so, its holder is
    whoever's land is nearest to its point, if that land is within 25 m;
    land covering the point is 0 m away, so it wins then.
    Distances count in whole millimetres, rounded down. Of lands equally near
    (such as two whose shared border runs through the point) the one that
    gained land last wins. With no land within 25 m nobody
    holds it. So a loop that passes by within 25 m takes it without enclosing
    the point when no one holds land nearer, and a pin on the edge of a loop
    does not hang on GPS jitter.
    The holder follows the current land: when no claim holds it, one that
    brings land nearer than the holder's takes it, and losing the land that
    holds it hands it to the nearest land within 25 m, or to nobody.
    Disputes, joins and deletions move it as they move the land, from the
    start. Claims before its approval count too. The holder holds it since they
    became its holder (or its approval, if later). An approval always falls
    in the current season, so a final season never changes (rule 6). Phone
    and server score it with the same code, so they show the same standings.

## Landmark photos

38. A holding of a landmark lasts from when its holder became its holder (rule
    20) until they stop being it; co-owners hold it together, as one holding.
    A holding has at most one photo, shown on the landmark's card while the
    holding lasts. Any of its holders adds it, replaces it or removes it, at
    any time while they hold the landmark: from the landmark's card, or from
    the detail of a run whose land holds it now (the claim of that run or of
    a partner's run of the same group). There is no other time limit. A new
    photo replaces the holding's photo for everyone; removing it deletes it.
    Photos never count for points.
39. When a holding ends, its photo no longer shows: the next holder starts
    without one, and so does a holder who takes the landmark back. The server
    keeps a replaced or ended photo, so History shows each landmark with the
    photo of its holding at that moment. A photo belongs to the holding that
    covers the moment it was added and has its adder among the holders, the
    newest such photo winning. Disputes, joins and deletions move holdings
    from the start (rule 20), and the photos move with them: a photo whose
    adder did not hold the landmark at that moment, once the log is replayed,
    never shows, and shows again when a later change gives that holding back.
40. Adding a photo offers the player's newest photo of that landmark from an
    earlier holding ("Use your last photo"), when there is one they did not
    remove. It is the same picture again, without a new upload, and counts as
    added at that moment.
41. A photo is a JPEG of at most 1600 px on its long side, shrunk and
    stripped of its metadata (location, camera, time) on the device; the
    server takes at most 1 MB and 2048 px, strips metadata again, and takes
    at most 20 new photos per player a day (removed ones still count; using
    a photo again or removing one is free). On the phone a photo waits and goes
    to the server with the next sync, like a feedback report; the web app
    sends it at once (nothing is queued). A photo whose adder no longer holds
    the landmark when it arrives is refused, and the phone says so once
    ("You no longer hold Westertoren") and drops it. A removal names the
    photo it removes: should another photo have come before it arrives, that
    one stays. The host can delete any photo with an admin command (with the
    server stopped), as its holder's Remove does. A player the admin removes loses their photos, and their
    changes no longer count once the log is replayed (rule 39): a holding
    they shared shows its remaining holders' newest photo.
47. Every player can react to a landmark photo of somebody else (co-holders to
    each other's too) with one of six emojis: ❤️ 😂 🔥 😮 👏 💪. Nobody reacts
    to a photo they added themselves. A player has one reaction per picture:
    another emoji changes it, the same one again takes it back. Any photo that
    shows takes reactions at any time, in History too. They belong to the
    picture, not to the holding: a new photo starts without any, a photo used
    again (rule 40) keeps those it had, and every holding that shows it shows
    the same ones. A replaced photo keeps its reactions for History; removing
    a photo deletes them, and a player the admin removes loses the ones they
    gave. Everybody sees who reacted with what. The player who added the photo
    is told of it once per picture and reacting player ("Viola reacted ❤️",
    "To your photo of Siegestor"), whatever that player changes, takes back or
    sets again later. Reactions need a connection (nothing is queued) and
    never count for points; nobody is told of a new photo.

## Closing a loop by hand

21. You can close a run of yours by hand that does not end within about 50 m of
    its start, for example when the watch started late, within the window of
    rule 15 (7 days from its sync, while its season is not final). This holds
    for imported runs too: the window counts from the sync, not from the end of
    the run as the 7 days of rule 8 do. It then counts as if you had run
    straight back from its last point to its
    start (to where its last part began, after a pause that resumed more than
    about 50 m away; rule 2), however long that line is. The land this adds
    beyond the run's own land is claimed as of now, like a run synced now
    (rule 7); parts of it under 20 m wide and pieces under 0.1 ha are dropped
    (rule 2), and with none left there is nothing to close. The run's own
    claim stays as it was: land others took from it meanwhile stays theirs.
    The added land is never run together (rules 10 and 14), a run is closed at
    most once, and deleting the run removes the added land too. Everybody sees
    that the loop was closed by hand. Honor system (rule 9).

## Screens

- Map: the shared territory in each player's color with a name per owner, the
  header with the season, my points and the best two others (rank, name,
  points) on top (a tap on one opens that player's view, mine showing my land;
  a player without land has nothing to frame, so theirs opens the
  leaderboard), and the dock at the bottom: Landmarks, its badge counting the
  proposals that need your vote (none at 0), History, Standings (the
  leaderboard) and Run, whose menu holds the ways to add a run (Look > Dock).
  Above the dock "My location" (with
  location permission): the map goes to my last known position and shows it as a dot
  for a minute ("Your location is not known yet" without one).
  A message of the moment always shows under the header, and so does
  the first news card: what a notification told is there when its tap opens
  the map, and stays until put away with its X, on each phone. There are three:
  land taken ("Bob took 1.20 ha from you", all of it since the card was last
  put away; Show frames the land lost and, in the app, outlines it until the
  card is put away or a run starts; in the web app for a few seconds, and
  puts the card away), a run found
  to be shared with mine ("Shared with Bob", with "We didn't run together"
  while that is possible) and a request of mine accepted ("Bob accepted"). A
  run deleted or disputed meanwhile takes its card along. Land taken is part of a larger card once the last look is 4
  hours or more ago, "Since Dec 24, 21:47": my new rank and the points won
  this season ("Up to 4th · +38 points"), the land taken from me, and the land
  others claimed ("Cleo and 2 others claimed 24.1 ha"; runs with me, what they
  took from me and gains under 0.1 ha left out). Show frames and outlines
  all of that land the same way until one of those runs is deleted or
  disputed too: in the web app the newest 20 claims of each kind; in the app
  of what others claimed what is left, of the newest 50 claims, or the newest
  claim whole when nothing is, which needs a connection. In the web app no
  other card shows beside it. It shows only to a player
  who claimed land before, and only when the rank changed or land was taken
  or claimed: points alone always grow. The last look is when the card was
  put away, or when the app was left, freshly synced, with nothing of this
  to tell; looks less than 4 hours apart add up. Other
  notices show one at a time, by importance: an update ("Update to 0.5.0"), a missing permission, join requests (newest first), further news, the new month's card, what's new after an update (rule 46), and last, once a sync went
  through, for a player who never claimed land (a run without a loop does not
  count; a deleted run is as if never run) and holds none, a first card,
  "Claim your first land" ("Run a closed loop or import one. The land inside
  is yours.", "How it works"); "+N" unfolds the rest. The header says the month and the days
  left ("January 17 days left"); a tap opens "How it works". In
  the first 48 hours of a month a line under the score says
  when last month is final ("December final in 33 h") and opens its
  standings. A season is provisional until it is final, and the screens use
  just these two words for it. In those 48 hours the new month's card
  shows (remembered per season), to players who were in last month:
  "January has begun" and one sentence ("Points are back to 0. Your land
  stays and keeps scoring."; "Land stays" for a player without land), then
  the numbers as chips: my rank and points so far
  if I scored ("You 1st · 22,562"), and the next aging step of my land
  (below) as an amber chip ("115 ha → 75 % on Jan 7"), which shows that land
  on the map when tapped (the card goes then). When last month is final only
  the line under the score says. What can still change last
  month is said once, in the leaderboard.
  Got it puts it away; "December standings" opens last month in the
  leaderboard and the card is still there after. A player who holds no land
  and did not score last month gets one card in its place and in place of
  the first card: "January has begun", that everyone starts at 0 points, a
  good moment to start, and how land is claimed; "How it works" and Got it. No
  notification comes for it. Once last month is final its recap (below)
  opens once by itself over the map, for every player who was in that
  month, whether they scored or not (remembered per season). My badge in the
  header shows a sync, and lines under the score say when one failed or runs
  wait ("2 runs waiting"), a tap syncs now (Look > Dock). An amber line under
  the score follows while land of mine steps down within 3 days ("12.4 ha →
  75 % on Jan 7"): at least 1 ha of it. That land has a dashed amber edge on
  the map, and more than one step reads "… and 2 more". A tap opens "About to
  age": each piece with its shape, what it drops to and when, the map framing
  the first (or the one tapped) with my land bright. "Let it age" on a piece,
  for land far away or not worth the run, takes its edge and its line away
  until it is claimed again, on this device; Undo next to it brings them
  back. "Aging reminders" on You turns the line and the edges off. The new month's card takes the line's
  place while it tells of a step. The next aging step of my land, where the new month's card or the
  recap tells it, is tappable: the map frames that land and
  outlines it for a few seconds, and a toast says the step ("115 ha → 75 % on
  Jan 7"). You show as "You" in your color everywhere (header, leaderboard,
  land, land story). Names do not overlap: your own
  go first, then the largest land; zoomed out, small land has none. From
  street level (zoom 14) faint streets show over the land, and from zoom 15
  the names of main streets, below them. Tap land for its story: who
  holds it and since when in one line ("Bob · since Dec 4, 08:10"), the run
  that took it as one tappable row ("Run · 34.9 ha", "Cleo's run · 2.1 ha"
  when its runner holds none of it; with its land in hectares;
  its effects as one row of chips (Look): "−25 % aged" with "−50 % on
  Feb 5", "+10 % group" with "3 runners", and "+12 steal";
  "Loop closed by hand" when that land came from closing a run's loop, rule
  21; the row opens its detail, another player's too), earlier holders (holdings of under 10 minutes that only became a joint
  holding are left out); the outline marks the part of that run's land the
  holders still hold. Tap a player's name (solo land; a shared one tells
  the land's story) or their row in the leaderboard (mine too) for the player
  view: their land now (shared land included) stays bright while other land
  dims, the camera frames it, and a card shows their badge, name, rank,
  points and land, a bell that follows them (rule 45; not on my own), and,
  without a heading, their runs that claimed land (newest first, deleted
  ones left out; a run without a loop is not known): when, the land claimed,
  from whom ("from you") and shared with whom, and "closed by hand" for the
  land a run's loop closed by hand added (its own row, with its own time and
  land). Among them, in time order, the
  runs of others that took land from them (once per run run together, not
  under 100 m², not runs they are part of): when, by whom ("Taken by you")
  and how much ("−0.80 ha"). A tap on a run frames all its land and shows it
  as a run's detail does: all the land it claimed (with its closing by hand,
  from either row), even where others took it since, in their pastel color
  with a white edge, while all other land dims, theirs too, and your own runs,
  pending and lost land hide. On a loss it frames the taking run and
  outlines what it took, their land staying bright. Either way
  the run's whole track shows over it in its runner's color, as uploaded
  (the line back of a run closed by hand dashed; of a run run together
  only that runner's track); it is loaded from the server when tapped, kept
  for the last few runs, and without an answer only the land shows. Close, Back or a tap
  elsewhere on the map closes the view. Each approved landmark shows as a
  round marker with its icon, filled in its holder's color (co-owners in
  pie slices, one per owner as in their badge), grey while nobody holds it,
  with a small camera on a dark dot on its rim (top right) while its holding
  has a photo (rule 38; one waiting on the phone counts, so it shows at once);
  pending proposals do not show (one opened from the Landmarks screen shows
  there). Landmarks always show, above the land and
  its names, which give way to them; zoomed out they shrink. A tap on one
  opens its card: icon, name, "Y · since Dec 4", the day Y
  became its holder (the claim that made them its holder, or its
  approval when they held it already), or "Nobody yet", and a green "+20 ha"
  chip, with the holding's photo (rule 38) above them, "by Y" in a corner
  for a co-owned holding; a tap opens it full screen. Under the photo, there
  and full screen, are its reactions (rule 47): a chip per emoji with how many
  chose it, mine marked. A tap on a chip says below who they are ("You, Tom
  and Lena"), one more puts that away. On a photo of somebody else the round
  "React" button before them opens the six emojis in the same place, mine
  marked; a tap on one sets, changes or takes back my reaction and closes
  them. The chips change at once, and turn back with a notice when the server
  does not take it or cannot be reached. A photo of mine has no button, and a
  photo without a reaction only the button. A holder whose holding
  has none sees "Add a photo" (the camera or a picture from the phone, and
  "Use your last photo" when rule 40 offers one); with a photo, its menu
  offers a new one the same ways, and "Remove" (asked first). Close,
  Back or a tap elsewhere closes it; it never shows with the land story or
  the player view. A long press on the map (no card open) or "Propose a
  landmark" on a landmark's card opens picking mode, with a player who has 3
  pending proposals told so instead: the header and the dock go, one line
  says "Move the map to place the pin", a pin stands
  fixed at the centre of the map (on the spot pressed) and the map moves under
  it. The approved landmarks and the pending proposals (hollow markers, shown
  only here and for one opened from the Landmarks screen) show with a faint
  300 m circle each. The pin is blue where the
  spot is allowed and grey with the reason where not ("Too close to
  Westertoren"), by rule 19 as the server applies it (own proposals that
  expired within 30 days included: the sync brings a player's own). "My
  location" (with location permission), Cancel (Back too) and "Place here"
  (only where allowed) are at the bottom. "Place here" opens a sheet: the
  name (1 to 40 characters, cleaned as the server does; a counter shows near
  the limit), a grid of the icons, three chips "2 approvals", "7 days" and
  "+20 ha" (read out as one sentence), Cancel and Propose. Propose sends it at once
  (nothing is queued; Cancel works while it waits). Taken, the sheet and
  picking close with "Proposed <name>" (the name
  as stored) and a sync follows; refused (too close by now, too many
  pending, a bad name) the sheet stays with the reason. Without an answer it
  may have arrived: name and icon lock and only Retry (the same proposal,
  never counted twice) or Cancel remain. Land you lost in the last 7 days shows as a faint dashed
  outline in your color. The tracks of your uploaded runs show too (not those
  waiting, refused or deleted); another player's only in their player view. Your tracks, position and land not uploaded
  yet are drawn in your color. The camera frames your last run the first
  time (without one all land, at most city-wide around the land nearest to
  you, else the last location or Germany) and again only for a newer run;
  otherwise it stays where you left it.
- Landmarks (from the map's Landmarks button and a proposal's notification;
  Back returns to the map): "Open proposals", a card per pending proposal:
  first those of others I have not voted on (expiring first) with a small
  still map of the spot (a picture of the map's own style, made once per
  proposal), its icon, name, "Proposed by X", its approvals as two round pips
  (read out "1 of 2 approvals") and its rejections as two square red pips
  (read out "1 of 2 rejections") with the time left as a chip ("4 d left"),
  and Approve and Reject. A vote shows at once ("Sending your vote…", then the
  card moves below the open ones with a check or a cross for my vote (read out
  "You approved", "You rejected") before its pips and chip, with "Reject
  instead" or "Approve instead" while it is pending); my own pending ones come
  last (expiring first, "Proposed by You", pips and chip, no vote). The
  deciding second yes says "Approved" and the landmark counts in the scores at
  once; the deciding second no says "Rejected" and the card goes. A refusal
  (decided or expired meanwhile, gone) or no answer says so; nothing is
  queued. "All landmarks":
  the approved ones with icon, name and holder since when in the holder's
  color, as on its card ("Y · since Dec 4"; "Nobody yet"), and the holding's
  photo (rule 38) as a small thumbnail at the row's end when it has one, those I hold first, then by distance from where the
  map was (else where my last run ended); a tap returns to the map, frames
  the landmark and opens its card. "Your past proposals": mine that expired or
  were rejected in the last 30 days, the latest first, greyed out, "Expired"
  or "Rejected". Last Propose, which returns to the map in picking mode where
  it is (or says that 3 proposals wait already). A section with nothing in it
  does not show; with nothing at all the screen says "No landmarks yet." over
  Propose. The small
  map cannot be moved or zoomed, so a spot I do not know cannot be found from
  it: a tap on it (a small mark in its corner says that it opens), or on the
  row of a proposal I voted on or of a pending one of mine, shows the proposal
  on the map. The map comes up with the spot framed, about 400 m to each side
  and above the card, under the proposal's hollow marker, with the land and
  the approved landmarks as on the Map screen; it is free to pan and zoom,
  and taps and long presses open nothing there. A card in the place of the
  landmark card shows the hollow marker, the name, "Proposed by X", the pips
  and the time-left chip; for a proposal of others also Approve and
  Reject, or my vote (the check or cross) with "Reject instead"; my own has no
  vote. A vote the server took returns to the list, which shows what became
  of it; a refusal or no answer says so over the map and the card stays.
  Close and Back return to the list where it was. A proposal that is no
  longer pending (approved, rejected, expired, gone) closes the view; expired
  and rejected ones do not open.
- History (from the map): a time slider over all seasons with month marks
  shows land, names, landmarks (those approved by then, in their holder's
  color then, a tap opening the card with the photo of that holding) and standings at any past moment (players without land
  or points then are left out, except you), with Play (one day per second)
  and "Now" ("Close" when at now). Each run is a bar on the slider in its
  runner's color, as tall as the land it claimed (runs too close to tell apart
  merge into one bar with the colors of up to three players),
  with a red mark above it when it took land from you; the played part of
  the track is lightly tinted and season starts are notches below it. Previous
  and next change jump from claim to claim; the claim reached by them, a drag
  or Play is outlined on the map in its claimer's color for a moment (the last
  one when several pass at once). Its panel takes the place of the
  dock; "Close" and Back close history. Tapping land there tells its story up to that
  moment. A list button in the panel, at its right, opens "Recent runs", a
  sheet over the map (the panel keeps its height): every claim of everyone,
  newest first, under a heading per month, one row each in its claimer's
  color: who ("You"; a run run together names its runners in one row), when
  ("Dec 20, 08:10"), the land claimed and from whom ("12.4 ha · from You,
  Nicolai"), a loop closed by hand its own row as in the player view. Only
  claims show (a run without a loop is not known), deleted runs not at all,
  and rows that took land from me carry the slider's red mark. A tap on a
  row closes the sheet and moves the slider to that claim, outlined as
  Previous and next do, and the map to its land, framed above the panel (the
  only move in history that moves the map); a tap on that land tells its
  story, whose run row opens the run. Back or a swipe down closes the sheet
  where the slider was. With no claims yet it says "No runs yet." Corrections apply here as for points: disputes and deletions count
  from the start.
- Season recap (a full screen sheet over the map or the leaderboard, for a
  final month: by itself once, from its notification, and from that month in
  the leaderboard at any later time; it scrolls as one, title included, under
  the X, with a fade at the bottom while more is below, and its two buttons
  stay at the bottom): "Season recap · final since Jan 3" over
  "December 2026", then my result in one large line: "You won December" with
  how far ahead of second ("10,971 points ahead of Bob"; "Tied with Bob"
  when shared), "You finished 2nd" with how far behind first ("10,971 points
  behind Ann"), or from 4th "You finished 4th of 6" with how far behind
  third ("2,844 points behind Cleo on 3rd"). Then the podium of the top
  three who scored (rank, name or "You", points, in their colors; ties as the
  standings rank them, each step as high as its rank; first always in the
  middle with a crown in ink and a larger badge; my badge there without the
  word, as my name under it says it; fewer when fewer scored).
  Then the awards (rules 42 to 44), mine first: on my color, "You won 2
  awards" with an (i) that opens "How it works" at them, and a white card for
  each, two in a row (a single or odd last one, and all with large fonts, in
  the full width): its medal (an icon on the winners' colors, split when
  shared, with a ring and ribbons), what won it in large ("340 ha",
  "41 days", "39.1 %"), its name, and with whom ("with Lena", "shared with
  Bob") or what for ("Dec 10", "most from Bob", "new land", "kept fresh",
  "holding landmarks", "of a perfect circle"). If I won none, "Your best place" stands there instead:
  "2nd Land thief", "40.0 ha behind Bob", and a bar each for the winner's
  value and mine (of equal places the first in the order of rule 42).
  Below, "Who won the rest" ("Who won" under my best place) has a row for
  each award of others, in the order of rule 42: its medal without ribbons,
  its name, who won it (both players of a Dream team, every winner of a tie)
  and the value (under the names with large fonts). A player who reached no award's minimum sees only this list,
  as "Awards" with the (i). Without any award the section is left out. A
  player who did not score sees the awards too. A special award (rule 48)
  follows as "Special award": one card on its winner's color with its medal
  (a star), its name, who won it, its text and the runners-up.
  If I scored: "Where your 22,562 came from", a bar split into land (in my
  color), landmarks, the group and the steal bonus with the same parts as
  chips ("Land 21,976", "+475 landmarks", "+111 steal", what aging cost in
  amber, as in the leaderboard), and two tiles of equal height: my runs
  that claimed land in it (not deleted) and my land at month end (the
  month's biggest loop is the award Biggest bite). If I did not, the result line invites instead:
  "January is wide open" and that one closed loop puts me on the board (from
  the 8th of the month: how many days of it are left, and that the land keeps
  scoring the month after), then "How it works"; who won shows on the podium
  below ("Nobody scored in December." without one), and the little there is
  stands in the middle of the screen. Last, under "Next for your land" and worked
  out when it shows, the next aging step of my land within about 30 days
  ("1,208 ha of your land drop to 75 % on Jan 9. Run a loop around them
  again to keep full points."; left out without one); "Show on map" closes
  the recap and shows that land (see Map). "Standings" opens that month in
  the leaderboard (Back there returns to the recap), "Show my land" my player
  view on the map ("Start a run" instead for a player who did not score;
  "Import a run" in the web app), Close and Back put it away.
  The recap comes from the server: the phone fetches last month's with the
  first sync after it is final and keeps every recap it fetched, so it shows
  offline too. An older month opened for the first time needs a connection:
  its name and a spinner show until it is there (the X or Back leaves), and
  without one: "The recap could not be loaded. Try again when online."
  What of my land ages next is as of the last sync.
- The recap's story: when a recap opens by itself or from its notification,
  it is told one screen at a time before the overview above; from the
  leaderboard it opens at the overview, where a play button beside the X
  ("Play the story") tells it again. Its pages: how the month opens, one for
  each award somebody won (in the order of rule 42), the special award (rule
  48) if there is one, and the podium last, as the finale. A month without points or awards has no story.
  - A bar per page at the top shows where I am, "Skip" beside it goes to the
    overview at any time. Nothing moves on by itself: "Next" (on the last
    page "See the overview") and a tap anywhere go on, a tap while a page
    still builds up shows all of it first. A small "Previous" (a chevron) left
    of "Next", from the second page on, goes one page back, and that page
    shows complete, without confetti or buzz. On the first page its room
    stays empty and takes no tap, so a double tap on it does not go on
    again. Back on the phone does too, and
    from the first page goes to the overview; in the browser the arrow keys
    turn pages and Escape skips.
  - The opening: "Season recap" over "November 2026", the month's claims
    coming down one after the other in their claimers' colors, and the
    month's runs, hectares claimed and players counting up. The picture never
    shows the whole map: it is a square around where most of the claims are,
    6 times as wide as the middle one of them (1.5 to 40 km), so a run on
    vacation cannot shrink the rest to dots. Runs outside it are counted
    below ("2 more runs elsewhere"). It draws at most 150 claims.
  - An award: its medal (grey until the winner shows), its name and what it
    is for, a picture of its own (see Motion), "Tom wins", then the first
    three places with their values as bars, and my place below them when it
    is not among them. A card says how I did: "You came 3rd of 3" with
    "205 ha behind Ole on 2nd", "You won it" with "50.0 ha ahead of Lena",
    "Shared with Mia" or "Nobody else got in.", or "You did not get in" with
    the award's least ("It takes 1 ha."). My place always shows, also when
    it is the last of a few. Full circle adds, also when I did not get in,
    what my runs of the month claimed next to circles as long as them ("Your
    runs: 2,186 ha · as circles: 6,103 ha").
  - A special award: its medal, name and text, a question mark that turns into
    the winner's badge with a crown, "Tom wins", and with runners-up the
    places, without values. The card says "You won it" or "You came 2nd" to
    those in it, and is left out for everyone else.
  - The podium: "And the winner is…", then third, second and first come up in
    turn, the winner with a crown, "Tom wins November" and my result in the
    words of the overview.
  - The winner's color fills the page when they show.
- Run: live track, distance, time, loops closed so far. A closed loop buzzes
  the phone (as a notification would, at most every 2 s) and shows "Loop
  closed +4.99 ha"; after 10 s without a GPS fix the screen and the recording
  notification say "GPS lost", the screen with the time since the last fix.
  When the phone's storage will not take the run's points, or the live loop
  detection fails, the screen says so and the run records on. A run whose
  recording was interrupted more than 30 minutes ago asks here before it
  records on: Continue or Finish run.
- Run summary: area claimed, from whom (with a "+12 steal" chip for the
  steal bonus it paid),
  shared with whom (each under its own
  heading; the first run of a group lists every partner, with a dispute per
  partner); the dispute names who keeps the overlap. Once the server took a
  run that does not end at its start, "Close the loop" (rule 21) is offered
  above Done while it can still be deleted and the line back adds at least
  0.1 ha as the phone works it out: "Close the loop?" shows how long the line
  back is and how much land it adds as chips ("91 m back", "+0.62 ha"; the
  line shows dashed on the map meanwhile), then what closing does in two
  sentences; Close asks the server (online only, nothing queued) and says
  how it went ("Loop closed: +0.62 ha", too late, no connection). A closed
  run says "Loop closed by hand · 91 m back · +0.62 ha", shows its line back
  dashed on the map, and its land, loops and "from whom" count the land the
  line added.
- Leaderboard: this month's full standings (a tap on a player's name opens
  that player's view on the map; the points without a unit, read out as
  "points") under the month with its days left as a chip ("24 d left") and an
  (i) that opens "How it works" at points and seasons, and under a graph of the month's points so far: one
  line per player in their color, named at its end ("You" for me, my line
  thicker; with more than 6 players the others lighter), over the days of the
  month; touching or dragging shows everyone's points at that time, most
  first. A Points | Land switch shows instead everyone's land in hectares over
  the month (in steps, each landmark held counted as 20 ha), the same way.
  Each row shows its numbers in columns after the name: its land in
  hectares, small and grey ("–" without land), with landmarks held as a
  landmark icon and "+20" before it, then the points, right-aligned so they
  line up from row to row ("0" without points).
  A tap elsewhere on a row folds it open (mine starts open, the others
  folded, a chevron on each) to show where
  its points come from: land, the group bonus, the steal bonus and
  landmarks, each in points and adding up to the row's points, with what
  aging cost next to land ("Land 120 · −34 aged"), bonuses in green and
  aging in amber as in the chips (Look).
  It is hidden while nobody has points yet or the month is minutes old.
  Past months, under a heading only once there is one, folded to their
  winner (and "You: 3rd · 4,084" when I scored lower) with a chevron: last
  month with one line until it is final ("Provisional for 33 h:
  deleting a run or a dispute can still change it.", the one place that says
  it); each final month "Final since Jan 3", with a Recap button that
  opens its recap (for every final month ever) and, unfolded, after its
  rows who was in it without scoring ("Dan and Eve did not score in
  December.").
  Opened from the recap or the new month's card, that month shows expanded.
- You (the settings, opened by my badge on the map): my badge, name and
  color (the only place to change it; the chips show who uses which color by
  initials). Followed players (rule 45, for all my devices) with "Everyone",
  "3 players" or "Nobody", a screen of its own: the switch Everyone, the
  switch New players ("Follow whoever joins later"), then every other player
  by name with the switch that is the bell on their card; while notifications
  are off on this device, its first row says so and leads to turning them on.
  With nobody else in the game there is no Everyone, on an older server
  neither of the two, or no row at all. This device: Notifications (in the web app one switch; in the
  Android app whether they are on, a tap opens Android's page for them),
  whether Android lets a run record with the screen off (with a check when it
  does; a tap says why it matters, what is in the way and links to fix it),
  "Aging reminders" (the map's line and edges of land about to age),
  "Feedback button" (on every screen), "Sync now" with when it last synced,
  and Devices (rule 24), a screen of its own with "Add a device" as its last
  row. Help: How it works, What's new with its version (rule 46), About with
  the version, the server, licenses and map attribution. In the web app
  "Sign out this device" comes last.
- Import settings, opened from the Run menu and the Import screen: Garmin
  Connect (Add key, off by default: where to create a key, that it stays on
  the phone and goes only to Garmin, Garmin's terms; with a key a status
  line, "Checked Dec 7, 21:47 · 3 imported, 1 skipped" or what is wrong,
  Check now and Remove key); Polar, when the host offers it (Connect
  Polar with what it means, then Polar's own page, on the phone in the
  browser; once connected a status line, Check now and Disconnect).
- My runs (from the Run menu): the runs
  on the phone with their status when it is not the usual one (waiting,
  upload failed, not accepted, deleted), with
  whom they are shared and "closed by hand", and my runs only on
  the server (rule 25), marked "Another phone" (recorded there), "Imported"
  (on another phone or in the web app), "Garmin" or "Polar"; tap a run for its detail: its
  track and land on the map, date and times in one line ("Mon, Dec 7 ·
  13:36–13:47", the year only when more than 11 months back), distance,
  duration, pace and loops in one line ("2.36 km · 10:48 · 4:35 /km · 1
  loop"), land (and "6.90 of 9.57 ha still yours" with a thin bar when
  others took some), where it came from and when it was uploaded in one grey line
  ("From another device · uploaded Jan 19, 09:12"),
  status while not uploaded (with the reason when the server refused it, or
  "Upload failed (500) · retrying later" while a failed upload waits),
  why it can no longer be deleted ("No longer deletable: December is
  final"; nothing while Delete shows), shared
  with, dispute, "Ran with someone?" (only while someone can be asked, on my
  runs only on the server too), "Close the loop" and the closed-by-hand
  line and dashed line back as on the summary, each landmark its land holds
  now with its photo or "Add a photo" as on the landmark's card (rule 38),
  Delete (in red; the
  confirmation names the run and says what deleting it does: "Delete the
  run of Jan 19?", its land going back to whoever held it before and
  everyone's points counted again, a loop closed by hand going too, an
  import coming back only when imported again by hand). "Run deleted"
  shows for a moment with a check.
  Importing a run again opens its detail, marked "Already imported".
  Another player's run (from a land story) shows the same over its land and
  track in their color: runner, date, times, distance, duration and pace
  worked out from its track (pauses as the gaps between its parts and the
  stops inside them; loaded from the server, without an answer "The route
  is not available" and the rest still shows), land, from whom, shared with,
  the closed-by-hand line and dashed line back; nothing to change but "we
  didn't run together" when I ran it with them. On any run's detail a tap on
  land opens instead the run that took it for its holders now, as the land
  story names it (nothing on land nobody holds or of the run shown, its
  partners' share of it included); Back returns to where the first
  run was opened, the X on the card straight to the map. A run deleted
  meanwhile closes its detail.
- Import (from the Run menu): a GPX file ("Choose a GPX file", a button), or a run, walk or hike from Health
  Connect (its card titled "Health Connect · last 7 days"; the rule itself is
  in "How it works"). Before saving it asks "Import anyway?" when the run looks like a
  ride (median moving speed above about 20 km/h, pauses left out) or covers
  the same time as a run on the phone (at least half of the shorter one). The
  same activity imported another way already (Garmin, then its GPX file: both
  imported, start and end within 5 seconds) opens that run instead, without a
  question and without a second copy. A
  session without its route (Garmin Connect writes none to Health Connect)
  says so and points to exporting a GPX file in that app. With a Garmin key
  a Garmin card lists the activities of the last week: new runs, walks
  and hikes with GPS come in by themselves, but one that looks like a ride,
  or that a run on the phone covers at least half of (the phone recorded it
  too), is skipped and listed with the reason and Import anyway (while under
  7 days old); others say "No GPS" or "Too old", and an imported one opens
  its detail. A short run on the phone inside a long one on the watch (the
  phone was started and stopped again, or its recording died early) does not
  stop the import: nobody is asked there, and the same run twice costs no
  land while a skip can. Garmin is not checked while a run records, so the
  phone's own run is saved first and the watch's copy skipped.
  With my key on the server (rule 27) that card lists what the server found.
  With Polar connected a Polar card, headed "From Polar", lists
  Polar's exercises of the last week in the same way. Without them, a row
  "Connect Garmin" (and "Connect Polar", when the host offers
  it) opens that section of the import settings, so the way runs get in by
  themselves is found where runs come in.
- Feedback sheet (feedback mode): kind, words, picture with marks, run.
- First start: server address, name, color, invite code; the address and the
  code say what goes in them (from the group's host), and an error shows in
  plain words under its field. "I already play" takes the server address and
  a code from another device of mine instead (rule 23).
- How it works (from the You screen, the header's month, the first card, the
  leaderboard's (i), the (i) of a recap's awards and the recap of a player who
  did not score; Back returns there): "In short",
  four lines with an icon each (a closed loop makes the land inside yours,
  1 ha scores 1 point per day, a loop around land takes it, each month starts
  at 0 points while land stays), then folded sections (the (i) opens its
  own): loops and taking land (the later run wins the overlap), points and
  monthly seasons with the 48 hour grace, aging (a bar of its steps, full
  points neutral, the aged steps amber), the
  group bonus (chips) and the steal bonus, the seven season awards, running
  together (shared land, stripes, disputes, "Ran with someone?"), a legend of the map drawn like the
  map (land with its name, striped shared land, the dashed outline of land
  lost lately, the outline of tapped land, land waiting to upload), the land
  story, history, landmarks (the bonus, the long press, the two approvals, the holder's photo),
  deleting runs, closing a loop by hand and imports.
- Notifications are asked for once, never right after joining: at the first
  Run (before the location question: the run's notification and a warning if
  recording stops), or for a player who imports first when land of mine
  first shows on the map; each time a short note on what they tell comes
  before Android's question, and either answer goes on.
- Update required: covers everything but a run being recorded and its
  summary; Download.

## Web app

For friends with an iPhone, and for anyone at a computer, where the map is
bigger: the same world, played from a web app that the gebites server itself
serves (the host's address, HTTPS), on the iPhone added to the home screen.
The rules are the same; what differs:

- Runs come in as GPX files, exported from a watch or another running app,
  or the server fetches them from Garmin (rules 26 to 29) or Polar (rules 34
  to 37), and claim at import like every import (rule 8: ended less than 7 days
  before). A web app on the iPhone cannot follow the location once the screen
  is off, so it records nothing itself. The server reads the file with the
  same code as the phone, so an import counts the same from either. A file
  of a run that came in another way already opens that run.
- The web app shows the same answers of the server as the phone, but keeps
  nothing but its token, so it needs a connection and has no offline map.
- A web app added to the home screen keeps its own storage apart from Safari,
  so joining happens there: opened in Safari on an iPhone or iPad, the page
  first says how to add it ("Share, Add to Home Screen"). Other browsers join
  right away.
- On a wide window the map fills the window and the other screens open as a
  panel beside it. A GPX file dropped on the window imports it.
- Notifications come as Web Push from the server (on the iPhone only in the
  web app added to the home screen, iOS 16.4 or later), the same ones the
  phone posts: land taken (the totals add up until the map is opened),
  shared land, "says you ran together" and accepted, a run of a player I
  follow (rule 45), a reaction to my photo (rule 47; a tap opens the photo), a landmark proposal
  that needs my vote and one of mine rejected, the season being final (a tap opens its recap), a run the server fetched
  from Garmin or Polar (imported, with the open loop or what it changed as
  on the phone, or skipped), and for a feedback admin the reports of others (rule 16). The server works them out as
  the phone's sync does: nothing from before turning them on, each once, and
  land taken, proposals and fetched runs not to a device that has the map
  open (the other devices still get them); a rejection, a followed player's run and a reaction go to every device,
  since nothing on the map says them. The map says land taken itself, as the
  phone's card does: all of it since the card was last put away on that
  device (none of what came before joining). They are
  asked for once, never right after joining: a card when land of mine first
  shows on the map ("Notify me when my land is taken?", Turn on, Not now),
  and on the You screen (one switch, "Notifications on this device"); a tap opens what
  they are about. They belong to the device that turned them on (rule 25).
- The new month's card and the season recap are the phone's, from the
  server: the recap opens by itself once per final month on each device (for a
  player who joined before that month ended), with its story as on the phone,
  and from the leaderboard's final months. The card sits under the map's header; so does the first card for a
  player who never claimed land.
- The map has the new look (Look, Dock): header, dock and Run menu. It
  records nothing, so the menu's main button is "Choose a GPX file", which
  imports the file at once; Garmin and Polar are rows to connect, or say how
  the last check went and open what came in. The browser asks for the location
  the first time "My location" is used. On a wide window header and dock keep
  to the map beside a panel; while the leaderboard is open as the panel, the
  header leaves out the scores (its rows say the same) and Standings shows
  selected, a click closing it.
- History's "Recent runs" opens as the panel beside the map on a wide window,
  so the slider and the map stay in sight; a click on a row moves the slider
  and the map and keeps the list open.
- How it works leaves out of its map legend what the web map does not draw:
  land lost lately and land waiting to upload.
- The Landmarks screen's proposal cards have no small map: a tap on the row
  of any pending proposal (a chevron at its end says that it opens) shows it
  on the map as on the phone, the panel beside the map closing meanwhile.
- A landmark photo comes from a file picker (on the iPhone the camera or the
  photo library) and goes to the server at once; the card offers "Add a
  photo", "Use your last photo", "Replace photo" and "Remove photo" as
  buttons. Offline a message says so and nothing is kept.
- My runs lists every run of mine the server holds, those without land too
  ("No loop", to close by hand or delete), since the web app keeps no runs
  of its own; the run summary opens any imported run with "Show run".
- In feedback mode Feedback is an icon in the map's header, and a button in the header of every other screen, a recap's
  story included.
- The web app always comes from the server it talks to, so it never needs an
  update card or "Update required". What's new (rule 46) shows once the new
  version runs in the browser; its card sits where the new month's card does,
  after that one and before the first card.

Web milestones:

- W1 Play: join, the map (land, badges, landmarks, standings strip, holder of
  tapped land), GPX import with its summary, leaderboard, landmarks (vote,
  propose), settings (color, How it works).
- W2 Stories: land story, player view, run detail with track, history, my
  runs, disputes and "Ran with someone?", deleting a run, closing a loop by
  hand.
- W3 Polish: feedback mode, season recap and the new month's card, first card and notices,
  notifications.

## Devices

22. A player can play on several devices at once (phones and web apps), all
    signed in as the same player: every device is a token of its own on the
    server, with a name ("Pixel 8", "Firefox on Linux") and when it was last
    used.
23. A signed-in device adds another: "Add a device" under Devices shows a
    one-time code (8 characters, valid 10 minutes) and a QR code of a link that
    holds it, with its time left as a chip and one line on what to do on the
    other device. On the new device First start has "I already play", where the
    code goes (opening the link fills it in); the new device is then that
    player, without the invite code. Nobody confirms it: whoever has the code
    within the 10 minutes is the player. Wrong codes are limited like wrong
    invite codes.
24. The You screen leads to my devices ("This device" first) with their name and
    when they were last used; any of them signs out any other ("Sign out"),
    which then shows First start. The host's handover (a code for a player
    without a signed-in device, such as after losing the phone) stays.
25. What is decided on the server is the same on every device: land, points,
    joins, disputes, deletions, landmarks. A file or Garmin activity imported
    on two devices is the same run and claims once. What a device keeps for
    itself stays there: runs recorded but not uploaded yet, the Garmin key,
    notifications, feedback mode. The phone's My runs lists the runs on that
    phone and, from the server, my runs from other devices or fetched by
    the server, those without land too ("No loop"; without distance there; a
    tap opens them as a run from a land story, with where it came from,
    "Close the loop" while it is offered (rule 21) and Delete).

## Garmin on the server

26. For players without the Android app (the web app on an iPhone or a
    computer), the server can fetch their Garmin runs itself, with their own
    Garmin Personal API key. The host switches this on; it is off unless the
    host does. A web app cannot ask Garmin itself (Garmin does not allow
    it), so the key has to go to the server.
27. A player keeps their key in one place only: on their Android phone (as
    before) or on the server. Choosing the server first shows a notice to
    accept: Garmin's terms say the key is for the player's own use and may
    not be shared; giving it to the gebites server shares it with the host
    and lets the server use it, and Garmin may revoke the key or suspend the
    player's API access. A second notice says that the Android app keeps the
    key on the phone, shares it with nobody, and is the better choice where
    it can be used. While the server holds a player's key, the app offers no
    key of its own ("Your Garmin key is on the server") but shows and runs
    the server's checks (rule 28), and while a phone
    holds one, the server is not offered ("Your Garmin key is on your
    phone"). Removing the key in either place frees the choice.
28. The server checks Garmin for each such player at the interval the player
    picks: every 30 minutes, every hour (the default) or every 3 hours, and
    on "Check now" (at most every few minutes). It imports as the phone
    does: new runs, walks and hikes with GPS that ended less than 7 days
    before, the same run for the same activity, rides and runs another
    device recorded skipped with the reason and "Import anyway" while under
    7 days old, deleted activities not again unless imported again by
    hand (rule 15). In the web app and the Android app alike, the Import
    screen shows the Garmin card, and the import settings show the status
    ("Checked Dec 7, 21:47 · 3 imported, 1 skipped" or what is wrong), the
    interval, Check now and Remove key. Only the web app gives the server a
    key: on Android a new one stays on the phone (rule 27).
29. On the server the key is kept sealed with a secret of the host's, never
    sent back to any device, logged or written to a backup unsealed, and
    deleted when the player removes it or is removed. A refused key stops
    the checks until a new one is added.

## Aging and bonuses

30. Land ages from its claim: from the sync of the run that claimed it (for
    co-owned land the later sync, rule 11; for land added by closing a loop
    by hand, the close, rule 21). It earns 100 % of its points for 30 days,
    then 75 % for 30 days, 50 % for 30 days, 25 % for 30 days, and 10 % from
    then on, never less. A step changes to the minute, like the points
    themselves. Only a new claim makes land fresh again: closing a loop
    around it once more, by its holder or by whoever takes it. Running
    through it without closing a loop does not. Hectares, the Land graph and
    landmark holders do not age, and neither does a landmark's bonus.
31. Co-owned land earns each co-owner a group bonus on top: +5 % with 2
    co-owners, +10 % with 3, +15 % with 4 and +20 % with 5 or more. It counts
    the co-owners the land has at that moment, so a dispute that sends one
    out lowers it from the start (rule 13), and a partner taking the land
    alone makes it solo land without one (rule 12). It applies to aged
    points (75 % with 3 co-owners earns 82.5 %), and not to a landmark's
    bonus.
32. Taking land from other players pays a one-time steal bonus of 0.5 points
    per hectare taken, counted at the claim in its season, whatever the age
    of the land taken. Land taken from co-owners counts once, not once per
    owner. Land counts as taken only from players who are not among
    its new owners: a group running over a member's land shares it and pays
    nobody a bonus for it, also when that member's run joins the group after
    a partner's run synced first. Nor does a run together pay for land
    taken from a partner of that run, in its shared part or its runner's
    own part. Each runner of a group gets it in full for the land their claim
    took. Disputes, joins and deletions change it from the start as they
    change the land: a deleted run's bonus goes, and so does the bonus for
    land taken from a run that is deleted later. Land added by closing a
    loop by hand pays it too.

33. GPS puts two runs of the same path a few metres apart, so a claim's edge
    leaves thin strips next to older land. After each claim, land left
    narrower than 30 m between its edge and older land of the same runner
    or group goes to the claim (for a joint run, to its shared land, as do
    strips of a runner's own extra land under 30 m next to it), and land of other
    players left narrower than 20 m goes to the claim too. Only strips the
    claim makes move: land of other players that was already that narrow
    before stays with its holder. Own land of the runner or group that the
    claim cuts down to a piece of its own, narrower than 30 m everywhere and
    mostly within 30 m of the claim, goes to it whole, even if it was that
    narrow before. Specks under 1 m² of other players' land left beside a
    claim go to it too but pay no steal bonus. Land nobody holds left narrower
    than 30 m between the claim's edge and older land of the same runner or
    group goes to the claim as well (for a joint run, between its shared land
    and the group's land, to its shared land), so two runs of the same street
    leave no gap or hole between them; a short bay of either that such a gap
    closes off goes with it. Land of others moved counts as taken (rule 32),
    land nobody held as new; all moved land is fresh for aging (rule 30), and
    it is shown and scored like the rest of the claim.

The server counts aging, both bonuses and the strips; the phone and the web
app show its numbers.
Since older apps would count differently, the app version that brings them
is the oldest one the server serves (rule 17).

## Season awards

42. A season has seven awards, always the same, so players can aim for them
    (a special one may come on top, rule 48).
    They pay no points and never change the standings:

    | Award | Goes to |
    |---|---|
    | Biggest bite | the largest single claim |
    | Land thief | the most land taken from others, as the steal bonus counts it (rule 32) |
    | Explorer | the most land claimed that nobody held |
    | Gardener | the most own land claimed again (co-owned land included), whatever its age |
    | Landmark keeper | the most landmark days: one per landmark and day held, to the minute, each co-owner in full (rule 18) |
    | Full circle | the roundest runs for their distance, averaged over all of a player's runs |
    | Dream team | the two players with the most land run together |

43. Awards count the claims accepted within the season, and landmark days
    within it. All but Biggest bite add up over the season, so the same land
    counts each time it is run. For runs together, Explorer and Gardener see
    land an earlier run of the group covers as it stood before that run, so
    each runner gets credit for their own loop whoever syncs first. For Dream
    team a run that joins a group counts its shared land once for its runner
    with each partner; a group of three is three pairs. Full circle: a run's
    roundness is the land it claimed (its loop closed by hand included, the
    line back then part of its distance) as a share of a circle as long as
    the run, the most it could have claimed. A player's value is the average
    over all their runs of the month that were not deleted, weighted by
    distance, in percent with one decimal; a run without a loop counts as 0.
    A run counts for the month it was uploaded in, with all its land, also
    when its loop was closed by hand in the first days of the next.
44. An award needs at least 1 ha, or one landmark day, or for Full circle
    10 km run in the month and at least 0.1 %; one nobody reached is left out. Players whose shown values are equal share it. One player can
    win several. Awards show only once the season is final (rule 6), so
    disputes, joins and deletions never take one back. Every final season has
    them, also those from before there were awards. The server works them
    out; the phone and the web app show the same.

48. On top of those, the server's admin can give a season one special award by
    hand, a surprise: a name and a text of their own, a winner and, if they
    like, runners-up in order. Nothing tells of it before the season is final,
    and "How it works" and "What's new" never do. Like the others it pays no
    points and changes no standings. It is set in the server's settings, not in
    the apps; without one nothing shows.

## Following players

45. Any player can follow any other: a bell on that player's card, off until
    tapped, tells me when a run of theirs claims land ("Lena ran", "Claimed
    12.00 ha"; a tap opens the run). A run without a loop is not told, as nobody but its
    runner knows of it; closing its loop by hand tells it then. Each run is
    told once, nothing from before following, no run that ended more
    than 24 hours ago (an old import), and none I am told about anyway, because it took land from
    me or is shared with me. It comes after the run is synced, never while
    somebody is out running. Whom I follow is kept on the server for all my
    devices; nobody is told who follows them.
    The screen Followed players (from You) has every bell in one list, and two
    switches over it that do not change each other. Everyone is on exactly
    when all other players are followed: turning it on follows the rest from
    now on, turning it off follows nobody. New players, off until turned on,
    follows whoever joins from their joining on; while it is off, somebody
    joining turns Everyone off, as not all are followed any more. So all but
    one, and new ones too, works.

## Polar on the server

34. Players with a Polar watch or a Polar app can connect their Polar
    account, and the server then fetches their runs from Polar itself. The
    host switches this on by registering their server with Polar; it is off
    unless the host does, and then not shown. They connect it in the
    Android app or in the web app, once for all their devices: the server
    does the fetching either way. From the Android app Polar's page opens in
    the browser, which then says to go back to the app.
35. "Connect Polar" first says what it does: from then on the server fetches
    the exercises the player syncs to Polar (Polar hands out none from
    before), keeps their runs, walks and hikes with their route as runs of
    the player's, which every player sees as land, and keeps the access Polar
    grants sealed (rule 37). Polar's own page then asks the player to allow
    it. Disconnecting in the import settings ends it at once. Runs that came from
    Polar stay, as all runs do, and can be deleted like any other (rule 15).
    Polar can change or end this service at any time; GPX files always work.
36. Polar tells the server when a new exercise arrives; the server also
    checks every hour and on "Check now" (at most every few minutes). It
    imports as for Garmin (rule 28): new runs, walks and hikes with GPS that
    ended less than 7 days before, the same run for the same exercise,
    rides and runs another device recorded skipped with the reason and
    "Import anyway" while under 7 days old, deleted exercises not again
    unless imported again by hand (rule 15). The import settings show the status
    ("Checked Dec 7, 21:47 · 3 imported, 1 skipped" or what is wrong), Check
    now and Disconnect. A run from Polar says "from Polar" wherever its
    source shows.
37. The access Polar grants is kept sealed with a secret of the host's,
    never sent to any device, logged or written to a backup unsealed. When
    the player disconnects or the admin removes them, the server deletes it
    and asks Polar to withdraw it, even when Polar does not answer (after a
    removal, once the server runs again). If Polar withdrew it (the player
    disconnected in Polar Flow), checks stop until the player connects
    again.

## Milestones

- M0 Skeleton: Android project builds in the flake dev shell and in CI.
- M1 Record: start/stop a run, background GPS tracking, live track on a map,
  runs stored on device.
- M2 Claim: loop detection, polygon area, territory drawn on the map, run
  summary. Works solo and offline.
- M3 Score: points for land held over time, monthly season, history.
- M4 Shared world: identity, sync, contested land, leaderboard.
- M5 Import: runs from Health Connect and GPX files.
- M6 Notifications: get told when someone takes your land.
- M7 Polish: GPS filtering, pause/resume, edge cases.

## Design

- App: Kotlin, Jetpack Compose, English only (strings in resources), portrait only.
- Map: MapLibre with OpenStreetMap based vector tiles (for example OpenFreeMap).
  No API key.
- Location: platform LocationManager (GPS provider) in a foreground service.
  A gap between fixes stays a straight line when it could have been run; a
  gap of more than 30 s at more than 7 m/s on average (a vehicle) splits the
  track like a pause. Phone and server apply the same rule. The app asks
  (once, then at most daily while it matters) to exempt it from battery
  optimisation, with the system's one-tap prompt and the battery settings as
  the fallback, and a background job that needs no network, scheduled only
  while a run records, reports a run whose recording was stopped by the
  system ("Run interrupted"). Opened more than 30 minutes after the last fix
  of such a run, the app asks before it records on: Continue, or Finish run,
  which ends the run at its last fix. No wake lock: the foreground location
  service gets its fixes with the screen off. A run log write that fails or
  loop geometry that throws never stops a recording, and a broken run or log
  file is set aside instead of failing every start.
  Notifications by polling the server (platform JobScheduler, only with an
  account) and posting local notifications; once a season is final the job
  also posts "November is final" with my rank and points, once per season:
  only if I scored in it, only from a sync made after it became final and
  within a day of that, and not once its recap was on screen with the app
  open; a tap opens its recap. A sync that brings a new proposal of others that needs my vote posts
  "Lena proposed Westertoren" (once per proposal, on its own channel; a tap
  opens the Landmarks screen), but not while the app is on screen and not on
  the first sync after installing or joining, whose proposals only count in
  the badge. Voting on one removes its notification. One that brings the
  rejection of a proposal of mine posts "Westertoren was rejected" ("2
  players voted no.") once per proposal, on that channel, a tap opening the
  Landmarks screen, not on the first sync, and also while the app is on
  screen, since nothing on the map says it. For the same reason one that
  brings a run of a followed player (rule 45) posts it on its own channel
  ("Followed players") on screen too; turning a bell or a switch of the
  Followed players screen on asks Android for
  notifications when they are not allowed. A sync that brings a reaction to a
  photo of mine (rule 47) posts it on a channel of its own ("Photo
  reactions"), on screen too, once per picture and reacting player; the first
  sync that knows reactions only takes note of those there are. A tap opens
  the landmark's card with that photo full screen (only the card, or the map,
  once the photo is gone). A feedback admin's sync asks
  for the reports of others each time (everyone else's every 10 minutes,
  to learn that they became one) and posts them as rule 16 says, also
  while the app is on screen. No Play services, no
  Firebase.
  On screen the app syncs every minute, backing off up to five minutes while
  syncs fail; the version and the players are pulled when due, not every
  time. A run whose upload the server answers with an error that is not a
  final refusal (a 5xx, a proxy's 413) while the rest of the sync goes
  through is sent again a minute later, then after twice as long each time
  that happens, up to an hour, on screen and in the background; a sync asked
  for by hand (the chip, a pull on the leaderboard) tries it at once.
- Runs on the phone: every saved run is one file with all its points, and
  these files are all the phone knows for sure about my runs. In memory the
  app keeps of each run only what the lists and the home map need: its times,
  distance and source, where it ended, the box around it and its line as the
  home map draws it (simplified). They come from an index file next to the
  runs, so starting the app does not get slower with every run made. A run's
  points are read from its file only when something needs them: its upload,
  its detail, the land a run not uploaded yet would claim, a feedback report
  sent with the run. The index is a copy and nothing more: an entry counts
  only while its run file still has the size and time it was made from, a
  missing or broken index is made anew from the run files (the first start
  after an update that brings it reads every run once), and deleting it loses
  nothing. A run whose file cannot be read is never uploaded empty or in
  part: it waits for the next sync, and its detail shows what is known with
  "The route is not available". Old runs keep their facts and line on the
  phone, their route comes from the server: after a sync that got through
  and not while a run records, a run the server took, that ended and was
  synced more than 30 days ago and whose season is final (every window to
  close, delete or dispute it has passed) gives up its points, a few runs
  per sync, once the server has shown it holds the very same track. Its file
  is then replaced by a small one with only what the index keeps of it, so
  it stays in the lists and on the map when the index is made anew, and it
  can never be uploaded again. Its detail fetches the route; offline it
  shows "The route is not available".
- Garmin import: with the player's own Garmin Personal API key (on the
  phone; for the server see rules 26 to 29) the app asks
  Garmin Connect for new activities in the background job before its sync,
  when it comes on screen (at most every 10 minutes) and on Check now.
  Each new activity is downloaded once as a FIT file, read by gebites' own
  decoder, and saved like a GPX import; a deleted one comes back only with
  Import again on the Import screen's Garmin card (rule 15). A
  background import posts "Garmin run imported" with the distance and, once
  claimed, the land and what the run changed ("8.20 km · +12.4 ha · 5.00 ha
  from Bob. You now hold Westertoren."): at most two of a better rank, the
  landmarks it took and whom it took the most land from, in this order, a
  rank or landmark only while it still holds. A run that claimed nothing says "no loop closed".
  One that left its main loop open asks "Close the loop of your Garmin run?"
  instead ("8.20 km · no loop closed. You ended 140 m from your start.
  Closing it adds 12.4 ha."): its line back (rule 21) is at most 500 m and a
  quarter of the run's distance, and adds at least 1 ha and more than the
  run claimed itself, counting only land at least 30 m wide (the strip
  between the ways out and back is no loop). A tap opens the run, where "Close the loop" is. An
  activity the background check
  skips (a ride, or a run the phone recorded too) posts "Garmin run skipped"
  with the reason and until when it can still be imported, once per
  activity; a tap opens the Import screen, and the notification goes when
  Import opens or the 7 days are over. Neither is posted while the app is
  on screen. A refused key stops the checks until a new key is added; a rate
  limit or failures in a row wait longer.
  Polar runs, and Garmin runs with my key on the server, come from the
  server, so the background job asks it what its
  checks fetched and posts "Polar run imported" (with what the run changed, or
  "Close the loop of your Polar run?")
  and "Polar run skipped" in the same way, each once, and none that was on
  screen already, nor what was there before the first look.
  The key and token are sealed with a key in Android's keystore, kept from
  backups and feedback reports, and never sent to the gebites server.
- Backend: small Kotlin server (Ktor) with a database. It is the one place that
  decides who owns what.
- Landmark photos: the server keeps each picture in the database (so it is
  backed up with it), apart from the log, and hands out with the sync only
  what decides where it shows (landmark, adder, the moment it was added, its
  id); the phone places it with the holdings the server tells, so photos
  change nothing in the log. The picture itself is fetched when a
  card shows it and kept (the phone the last 60 on disk, the web app the
  last dozen), as a picture never changes under its id; without an answer
  the card shows without it. Reactions travel apart from the land and the log:
  a part of the phone's sync and a small answer of their own for the web app's
  poll, each sent only when a reaction changed. An app on a server without
  them shows none.
- Shared logic: loop detection, territory and scoring live in one Kotlin module
  used by both app and server, so offline preview and server truth cannot
  drift apart.
- Who works out what: the server keeps the log (claims, link events,
  landmarks), replays it and answers with the result: the land as the map
  draws it, the standings, land stories, player views and any moment of
  history. The phone records and imports runs, finds their loops and
  previews them, queues them until they are uploaded, and shows what the
  server says. It never replays the log, so an old phone is as quick with a
  long season as with a short one.
- What the phone keeps: each sync is one request for the land, the standings,
  my land lost and the facts of every claim (who, when, how much, from whom,
  run together with whom; no shapes), all as of the same moment. The answer
  is cut into parts (the land of each owner, every 64 claims, the standings
  and so on); the phone says which it has and gets only the others, so a new
  run costs the same however long the season is. They are
  kept in files, so the map, the standings, the player lists and "My runs"
  open at once and offline, as of the last sync. Whatever needs shapes of the
  past is asked for when opened and needs a connection: a land story, the
  land of a selected run, history and the season's graph. Offline a message
  says so and the map stays. While a run waits to be uploaded its land is a
  preview; what it took is known once the server has it.
- Notifications on the phone come from the facts: it remembers the last claim
  and link event it told about and tells what came after them, each once.
- Hosting: the flake exports the server package and a NixOS module (systemd
  service, state directory, port). Reverse proxy and TLS are the host's job.
- Access: APK from GitHub releases, or the web app at the server's address
  (see Web app). First start: pick a name (unique) and a
  color (colors may repeat), enter the shared invite code. No email, no
  password. More devices join with a code from a signed-in one (rule 23);
  losing every device loses the account unless the host hands it over. Before joining, the app
  sees only a health check and per-color usage counts (for the suggested
  color); players, claims and standings need the account's token.

## Look

Light theme only, direction "Board": the map reads like a friendly board game,
in its calmer form, see Dock below.

- Base map: very pale blue-grey ground, thick white rounded streets, soft blue
  water, soft green parks. No label clutter; the land is the loudest thing.
- Land: opaque pastel fill in the owner's color with a thin line in that color
  and a soft glow in it (where two lands meet, the newer claim's line is on
  top), and the owner's name ("You", "Tom") in the middle. Land of the same owner (or the same co-owners)
  shows as one piece, except where its claims are in different aging steps
  (rule 30): there a border keeps them apart, so a fresh loop inside an aged
  one stands out, and the border comes and goes as the steps change. A tap
  still opens the story of the claim under the finger, its outline showing
  that claim's land. A piece under 0.1 ha (a strip left by re-running the
  same loop) draws as part of the owner's land next to it, and scores with
  its own age all the same. One name shows per connected
  land of an owner. Aged land is drawn lighter at each step, so it
  clearly shows which land wants a run, almost white at 10 %. The name keeps owners in the same color apart; the
  colored line keeps land apart from the white streets.
- UI: white rounded cards with a soft shadow over the map, pale blocks on white
  screens. Primary
  blue is for actions and links only; numbers and headlines are in ink, Delete
  is red, and nothing that cannot be tapped looks like a button. Everything
  tappable is at least 48 dp; text grows with the system font size. The
  map's attribution stands small under the dock and the map's cards, never on
  one.
- Effects (aging and bonuses) show as small rounded chips: bonuses with
  dark green text on a pale green tint ("+10 % group", "+12 steal"),
  aging with dark amber text on a pale amber tint ("−25 % aged"), both
  passing 4.5:1 contrast and kept apart from the player colors and from
  Delete's red. The sign and the word always say what a chip means, so
  color is never the only cue. Detail such as the runners or the next
  aging step follows in small grey text.
  Other values (time left, an overlap, the line back) show the same way in a
  neutral chip, ink on the pale ground color ("4 d left", "91 m back").
- Dates: "Dec 6, 21:47" in lists and cards, "Sun, Dec 6, 2026" in headers; the
  year only for a date more than 11 months away.
- Type: Nunito, heavy weights (800 to 900) for numbers and buttons; figures
  of one width (tabular), so numbers in a column line up.
- Player colors differ in lightness as well as hue, so they stay apart for
  color blind players: start with blue #1E40AF, amber #F59E0B, teal #0F766E
  and extend the set the same way. Text is never set in a player color on
  white unless it passes 4.5:1 contrast.

### Dock

The look of both apps: "Board" made calmer, with more map and fewer boxes.
Screens says what each screen tells; where it describes an older layout, this
holds.

- Header: text on a white fade over the map, no cards or pills. Its first
  line says the month and the days left ("December 4 days left ?") and opens
  How it works; at its end feedback (feedback mode), a bare icon, and my
  badge, my initial in my color, which opens You. While the map syncs a thin
  ring turns around the badge; while that fails a red line under the score
  says "Sync failed", with "Try again". Below, my rank and how
  far the next one is ("21 behind Lena", "6 ahead of Tom" on rank 1) over my
  score, by far the largest thing on the screen in a light weight, and beside
  it the best two others with rank, name and points. In a month's first 48
  hours a blue line under the score says when last month is final. When land
  of mine is about to age, an amber line there says how much and when
  ("12.4 ha → 75 % on Jan 7").
- You: all that is about me and this device, not about the group, so the
  leaderboard has no way to the settings (Screens > You).
- News sits right under the header, white with a soft shadow, one card at a
  time as under Screens.
- Dock: one white row at the bottom with Landmarks (its badge the proposals
  that need my vote), History, Standings and the blue Run button. "My
  location" floats above its right end, the map's attribution stands small
  underneath.
- Run menu: everything about runs, from the Run button. My latest two runs
  and "All runs"; where runs come in from, with how the last check went; and
  the one main button, "Start a run" on the phone (which also has rows for a GPX
  file and Health Connect), "Choose a GPX file" in the web app.
- Land: pastel with a thin line in the owner's color and a soft glow in it
  instead of the white border; the owner's name on it ("You", "Tom") instead
  of a badge, short for shared land ("You + T"). A landmark standing there
  hides the name. Ground, parks and water are paler and streets thinner, so
  the land stands out more.
- Bubbles only for the few things that count something. Shadows are soft, not
  flat; corners are rounder.
- Three kinds of card, told apart at a glance: a run is white with one big
  light number; a person has a header in their soft color with the large
  initial breaking out of it; land shows its own shape cut out, breaking out
  of the card:
  - Run: a sheet at the bottom, Back, feedback, Replay and X floating over
    the map. Whose run and when, "55.4 ha claimed", then distance, moving
    and paused time, pace and loops as numbers over their labels (a stop
    nobody paused for, over 2 minutes with less than 50 m between the points
    around it, counts as paused), and a bar
    in the runner's color with "49.9 of 55.4 ha still yours". One grey block
    lists whom land was taken from ("+14 steal"), whom it is shared with
    ("+5 % group") and its landmarks ("+20 ha landmark"); the actions and
    where the run came from close it.
  - Person: rank, points and land in the colored header, their runs below as
    a line in time: a dot in their color for land claimed ("From You, with
    Ida"), a ring in the taker's color for land lost ("Taken by You").
  - Land: "Your land", "Tom's land" or "You and Lena", since when, and a
    strip of who held it, each as long as they did, today at the right end.
    Its effects and the earlier holders follow, and one button opens the run
    that took it ("Your run, 30.3 ha"). Other land dims, and
    the map slides up when the card would cover the spot tapped.
- A landmark's card has its marker, name, "+20 ha" and "You, since Dec 27",
  the photo, and what I may do as rows: "Add a photo" or "Replace photo", "Use
  your last photo", "Remove photo", "Propose a landmark". Its holders' land
  stays bright while the rest dims. Under the photo its reactions stand in one
  row of round chips, emoji and count, wrapping when they do not fit: pale
  ground, mine tinted blue with a blue ring, on the black of the full screen
  photo white on dark grey. "React" is a round chip with a smiling face; the
  six emojis and the names of who reacted take the line below. A screen reader
  says the emojis' names ("Heart, 2 reactions, one is yours"), not their
  pictures.
- The leaderboard is a pale screen with floating cards and round buttons: the
  month in large light letters over "2026, 4 days left" with a (?) for how
  points work, the Points | Land switch beside it, the graph's lines with the
  soft glow of land, then the rows. Mine lies on a light blue ground. The past
  seasons follow, each a card of its own with its Recap button.
- A proposal's card is a landmark's with a hollow marker: "Proposed by Mia, 5 d
  left", its approvals and rejections as rows of pips ("1 of 2", "with yours"
  under the one my vote counts in), then Reject and Approve.
- History: the date in large light numbers over a slider with a bar per run, in
  its runners' colors and as tall as the land it claimed, standing on the
  track; close ones merge, later ones than the time shown are pale, and a red
  mark stands above one that took land from me. Previous, Play and Next are
  below in the middle, Recent runs at the right; "Now" goes back and is "Close"
  when there. Recent runs has the same bars and marks the run the map shows.
- The recap is one white page with my color fading out at its top: the month in
  large light letters over "2026, final since Dec 3", my result, the podium,
  my awards as cards in my color, everyone else's as rows. Only the X and the
  two buttons at the bottom stay while it scrolls. Its story has titles at the
  left, the winner's amount in large light numbers beside "Tom wins", and the
  winner's color fading to the bottom.
- The Landmarks screen is pale with floating cards, as the leaderboard: a card
  per proposal ("Mia, 5 d left", its pips, Reject and Approve as wide tinted
  buttons), one card for all landmarks, one for my past proposals. The blue
  "Propose a landmark" stays at the bottom while the list scrolls.
- Proposing: a floating card at the top says "Propose a landmark" and "Move the
  map to place the pin" or, in red, why not here; Cancel and Place here are
  large buttons at the bottom. The sheet shows the icons without boxes, the
  chosen one ringed.
- Import, My runs and How it works are white with a large light title and pale
  blue-grey blocks. An imported run says "+24.1 ha" in large light numbers, then
  its distance, time and loops, whom land came from and is shared with, and
  Show run and Done. How it works has its four rules with an icon in a tinted
  circle each, then the folded sections in one block. The page to join is white
  with a light title too.
- Running: a white card at the top with distance and time in heavy numbers, to
  read at arm's length, and round buttons at the bottom: Pause in white, Resume
  in blue, Stop in ink.
- Dialogs are white cards with their buttons side by side in one width.
- Buttons: blue for the main one, tinted blue without an outline for the
  others, tinted red for a final one (Delete); no hard lower edge.
- In the web app, on a wide window the header is a floating card in the corner
  with the news below it, and the dock stands centered on the free map. Cards float at the
  left of it and leave the dock in use. On a phone on its side the header is
  that card too, the news beside it (away while a panel is open), and a card
  opened in history takes the slider's place until it is closed. In the app it
  does so on a low screen or with large fonts, and a tap on the map there
  pauses Play.
- A card is never taller than the map leaves room for: its top with the X
  stays, what is below scrolls.

### Motion

Motion marks a change in the game, nothing else: land won, land lost, points
and aging. The map stays still otherwise. On both apps, moving the same way.

- Claim stamp: new land comes down onto its place like a stamp, from
  slightly larger and faint to its size, then its glow pulses once
  as the land settles. About 400 ms in all.
- Land changing hands: land a claim took from others fades from the look
  the map last showed (its owners' color and aging step then) to the new
  owner's, its name swapping halfway. About 400 ms. Land becoming co-owned
  (rule 11) fades the same way to its co-owners' look. A claim that takes
  some land and claims some free land does both in its one turn: the land
  taken fades, the free land stamps in. Land I run again (mine already)
  stamps in. Where the map cannot tell the look it showed (its history not
  loaded yet), the land stamps in.
- Points and rank: when my points change on screen (the header, the
  leaderboard), the number counts up or down to the new value in about
  600 ms; a changed rank slides into place in about 300 ms, up when better,
  down when worse. The season recap's overview counts my points up once when
  it opens.
  Points first known (loading, a new phone) and those in history just show.
- Aging: land that reached its next aging step (rule 30) since the map last
  showed it fades to its lighter fill, and the border between it and fresher
  land of the same owner draws in from one end to the other. About 400 ms.
  All of it in view fades at once, not staggered and with no limit; a thin
  strip fades with the land it draws with.
- Run playback: a run's detail, once the camera has framed it and its track
  is loaded, plays the run once: a dot in the runner's color with a white
  ring moves along the track from start to end in about 2.5 s however long
  the run was, at an even speed, jumping the gap between parts (a pause, a
  vehicle) instead of running along it; a run closed by hand then runs its
  line back. Each loop's land stamps in as the dot closes it (the line
  back's at its end), in the runner's look as the detail shows the run's
  land, also where others hold it now (the detail does not set it apart
  from the rest); land the run moved beside its loops (rule 33) stamps in
  with its last loop. The run's outline grows loop by loop to its whole
  land. At the end the dot stays as the end marker and a small start marker
  shows where it began. A replay button (an icon, spoken label "Replay run")
  plays it again; a tap on land still opens its story. Leaving the detail
  ends it. Nothing plays when the route is not available, while a run
  records, on the run summary right after recording (its land stamps in
  instead) or on the web app's import summary; a run not synced yet plays
  only its dot.
- The recap's story (see Screens) is the one exception to all of the above:
  it celebrates a month that is over, so it may be flashy, and only there may
  something move that is no change in the game. Each page builds up in under
  3 s: third place, second, then who won, then how I did; the confetti is down
  after 4.3 s, and from then on the page is still. The awards' pictures:
  - Biggest bite: its loop is run once around, then its land comes down.
  - Land thief: tiles in the color of who lost the most to them tremble, then
    turn over to the thief's color in a wave.
  - Explorer: a compass spins in the fog, settles, and the fog lifts.
  - Gardener: a row of seedlings comes up, then flowers.
  - Landmark keeper: pins drop onto the map one by one, then light up.
  - Full circle: the circle of the winner's run that counts most for them is
    run once around, then the land that run got comes down inside it.
  - Dream team: two unknown runners come from either side, meet in the
    middle, and show who they are.
  Confetti falls in the winner's colors, and more of it in everybody's
  colors when I won, with a short buzz on a phone. Nothing outside the story
  takes this as its measure.
- What moves is what the map has not shown yet, not what just arrived: each
  device remembers the last claim its map showed, as the open map does for
  land taken. When the map comes on screen or a sync brings claims, every
  claim after that one animates (stamp or change of hands), whether it came
  from a background sync, Garmin or Polar on the server, another device or
  this one; then the mark moves on. A new device, a join and the first sync
  after them only set the mark: the world before never animates.
- Each device also remembers the time its shown land was aged as of: land
  that reached another step since then fades when the map comes on screen,
  a sync brings land or the clock reaches a step; land claimed after that
  time stamps in instead. A new device, a join and the first map of an app
  that had no such mark yet only set it. A mark older than four aging steps
  fades as one that old.
- New land waits for what moves in it (at most 1.5 s), so its new look never
  shows before the old one fades into it.
- Only what is in view moves, at most the newest 50 claims (all land of one
  claim moving together), staggered by 150 ms, the newest last; aging, all
  of it in view at once. The rest just shows and counts as shown. Motion
  never moves the camera: the land taken notice still takes me to land lost,
  where it shows still.
- What changes the past (a dispute, a deleted run, a landmark) is redrawn,
  not animated; so is history, whose outline already marks each claim.
  Land added by closing a loop by hand stamps in like a new claim.
- Timing: ease out, 150 to 600 ms except run playback and the recap's story; a new change cuts a
  running one short to its end state, never queues behind it. Taps never wait
  for motion (in the story a tap ends the build-up).
- Reduced motion (Android's "Remove animations", the browser's
  prefers-reduced-motion): changes show at once, run playback shows only the
  start and end markers, without a replay button, numbers jump to their
  value, the pages of the recap's story show complete at once, without
  confetti or buzz. Motion is never the
  only cue: everything it shows also shows still.
- Battery: nothing moves while a run records; the map's live track and
  location dot stay as they are.

### Copy

Few words; numbers and states carry the rest. On both apps, worded the same.

- One home per rule: a rule is explained once, in "How it works". Other
  screens show its current value (a number, a chip, pips) and at most an (i)
  (48 dp) that opens that section.
- Budgets: on the map no sentences, labels of at most 2 words; a card on the
  map a title up to 30 characters, a body up to 80, at most 2 actions; a
  screen at most one grey helper line; a dialog's title is the question and
  names the object, its body at most 2 sentences or 140 characters (the
  consequence, and "can't be undone" where true); a toast up to 40
  characters; an error what happened and what to do, up to 80. Outside "How
  it works" no text is over 120 characters; a test keeps it so, with a short
  list of texts that must say more (a required rationale, an honour rule).
- A hint only before an irreversible or costly step, in an empty state as
  the next action, as an error under its field, or once for a gesture that
  cannot be seen. Never to say what a visible control does.
- Numbers are not prose: number first and heavy, unit small, a label of at
  most 2 words, changes with a sign; bonuses in green chips, aging in amber
  chips, time left in a neutral chip, progress as pips or a bar. Only the
  unusual gets a label: no pill for the normal state, no heading over a
  single row, no section that holds only "nothing here", no fact twice.
- Tone: second person, present tense, one fact per sentence; no lists in
  brackets.
- Accessibility: color is never the only cue (chips keep their sign and
  word, pips are read out as "1 of 2 approvals"); a word dropped because the
  layout says it ("Distance", "points") stays as the spoken label; icon-only
  buttons have one; everything behind an (i) is reachable with a screen
  reader; chips stay readable at large font sizes.
