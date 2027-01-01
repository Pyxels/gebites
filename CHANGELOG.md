# Changelog

## [0.20.0](https://github.com/Pyxels/gebites/compare/v0.19.0...v0.20.0) (2027-01-01)


### Features

* **awards:** give a season a special award by hand ([238df07](https://github.com/Pyxels/gebites/commit/238df07f638150cae66011328972205f942f5d19))

## [0.19.0](https://github.com/Pyxels/gebites/compare/v0.18.0...v0.19.0) (2026-12-29)


### Features

* **app:** react to landmark photos ([b6e0203](https://github.com/Pyxels/gebites/commit/b6e0203e629437c5c45497e68b38f235c80b6ee8))
* **core:** claim only land at least 20 m wide ([8f50a57](https://github.com/Pyxels/gebites/commit/8f50a57903667bbddfd72edca28e2f3c0baaec32))
* **follow:** follow everyone and new players from one page ([3a6f56b](https://github.com/Pyxels/gebites/commit/3a6f56b6784096d013d33aeff3914460123600fe))
* **server:** take emoji reactions to landmark photos ([5a0885f](https://github.com/Pyxels/gebites/commit/5a0885f0d5782dbcf7bd32324b8dadf8f1026318))
* **web:** react to landmark photos ([259515a](https://github.com/Pyxels/gebites/commit/259515a49ace41f4a035a7424dce200280f7c1a9))


### Bug Fixes

* **core:** leave long stops nobody paused for out of pace and moving time ([b85f18b](https://github.com/Pyxels/gebites/commit/b85f18bcfb9ab438d8232268f55a387c10295f56))
* **import:** open the run that came in another way instead of a second copy ([ff0bb0b](https://github.com/Pyxels/gebites/commit/ff0bb0b3571792ff8e6fa17a8a9111d599f98fbc))
* **map:** draw the glow of land without dark spikes on jagged borders ([b4cbf8b](https://github.com/Pyxels/gebites/commit/b4cbf8b982436772aa63405cc7c756dadccaf4d8))
* **map:** put Show beside the land it shows on the "Since" card ([6434474](https://github.com/Pyxels/gebites/commit/6434474e6b17beee9e5ea993f95072c3cb7776de))
* **server:** migrate only with a sound copy of the database ([e377028](https://github.com/Pyxels/gebites/commit/e377028ca32f2c0a1c9ee40365c129d5ac6b9537))
* **server:** take the thin parts off the claims stored before ([5fb4835](https://github.com/Pyxels/gebites/commit/5fb4835c08bf569b85a55830cd60adcc8227415d))

## [0.18.0](https://github.com/Pyxels/gebites/compare/v0.17.0...v0.18.0) (2026-12-28)


### ⚠ BREAKING CHANGES

* **api:** work out the world on the server and sync only what changed
* **core:** let a claim passing a landmark take it

### Features

* **api:** work out the world on the server and sync only what changed ([3be5ec9](https://github.com/Pyxels/gebites/commit/3be5ec9aa29fe6270d1bcfa8c6a96f685dae317d))
* **app:** connect Polar and import its runs on the phone ([f7cd100](https://github.com/Pyxels/gebites/commit/f7cd10065c643f2c61c47242b756c6a3a6637e48))
* **app:** move the Android app to the new look ([b2fbfb2](https://github.com/Pyxels/gebites/commit/b2fbfb21a9f13a799193f440ae106031806b18a2))
* **app:** open and close runs that only the server has ([ba21b25](https://github.com/Pyxels/gebites/commit/ba21b252e61c5f0cd173328e0d7b4c79016e6241))
* **app:** show and run the server's Garmin checks ([45f8f9a](https://github.com/Pyxels/gebites/commit/45f8f9a7ec411e40ca5c9e8f48aab8bddd0690f1))
* **app:** show the world the server works out instead of replaying it ([3be5ec9](https://github.com/Pyxels/gebites/commit/3be5ec9aa29fe6270d1bcfa8c6a96f685dae317d))
* **app:** show which land is about to age, and let it ([b2fbfb2](https://github.com/Pyxels/gebites/commit/b2fbfb21a9f13a799193f440ae106031806b18a2))
* **app:** tell about the Polar runs the server fetched ([09886eb](https://github.com/Pyxels/gebites/commit/09886eb812a37405d6e50c15a6a56d913cdba8b9))
* **app:** tell returning players what changed on the map ([f6b06cd](https://github.com/Pyxels/gebites/commit/f6b06cdbba951596bf4748aa62f7ac1ce5df1088))
* **core:** let a claim passing a landmark take it ([6c98dee](https://github.com/Pyxels/gebites/commit/6c98dee3d11c87319fe004c22cf9231470b4ae22))
* **server:** tell what changed since the last visit and what ages soon ([7572057](https://github.com/Pyxels/gebites/commit/7572057a0debfd6c99c8ee99e0106364fc0eef37))
* **web:** move the web app to the new look ([e5a5b7f](https://github.com/Pyxels/gebites/commit/e5a5b7f503ea4c62bcaca21da1a0bb8e6ac6c58b))
* **web:** show land about to age and let it age ([e5a5b7f](https://github.com/Pyxels/gebites/commit/e5a5b7f503ea4c62bcaca21da1a0bb8e6ac6c58b))
* **web:** tell returning players what changed ([e5a5b7f](https://github.com/Pyxels/gebites/commit/e5a5b7f503ea4c62bcaca21da1a0bb8e6ac6c58b))
* **whats-new:** tell players what changed after an update ([81330c6](https://github.com/Pyxels/gebites/commit/81330c6714603b7a4f120769a0ff6e560796b454))


### Bug Fixes

* **app:** open the "Ran with someone?" sheet for runs only on the server ([b2fbfb2](https://github.com/Pyxels/gebites/commit/b2fbfb21a9f13a799193f440ae106031806b18a2))
* **app:** return to the map from screens opened by a notification ([b2fbfb2](https://github.com/Pyxels/gebites/commit/b2fbfb21a9f13a799193f440ae106031806b18a2))
* **server:** refuse a claim that cannot be worked out instead of stopping for good ([3be5ec9](https://github.com/Pyxels/gebites/commit/3be5ec9aa29fe6270d1bcfa8c6a96f685dae317d))
* **sync:** let one bad run hold up no other ([3be5ec9](https://github.com/Pyxels/gebites/commit/3be5ec9aa29fe6270d1bcfa8c6a96f685dae317d))


### Performance Improvements

* **core:** replay claims about twice as fast with an own noder ([3088d07](https://github.com/Pyxels/gebites/commit/3088d07e7c7072b8a420a3bdf9e93629402bb508))
* **server:** start from a snapshot and replay link events from their claim on ([3be5ec9](https://github.com/Pyxels/gebites/commit/3be5ec9aa29fe6270d1bcfa8c6a96f685dae317d))

## [0.17.0](https://github.com/Pyxels/gebites/compare/v0.16.0...v0.17.0) (2026-12-26)


### Features

* **app:** follow players and keep the news of notifications on the map ([3ab953e](https://github.com/Pyxels/gebites/commit/3ab953ea58fa4b15529c432a2450708ead55512e))
* **app:** take a final month's recap from the server ([84830c9](https://github.com/Pyxels/gebites/commit/84830c92b85a83c2edeea3c95ebdfbef4de353a6))
* **core:** add brown and orchid player colors ([211e4f7](https://github.com/Pyxels/gebites/commit/211e4f7695bc8d4c25cae7df2a3c8bbde8955c0e))
* **notify:** say what an imported run did or left open ([6884d83](https://github.com/Pyxels/gebites/commit/6884d83613f0e2c34ca8d453a15fda3f30303942))
* **recap:** add the award Full circle for the roundest runs ([c7697e2](https://github.com/Pyxels/gebites/commit/c7697e2074cbaf27e928ccd9cfb62ed66abbeb37))
* **recap:** give out six season awards ([f9920fa](https://github.com/Pyxels/gebites/commit/f9920fad51eac4186506ad917c504a0254b6a40c))
* **recap:** tell the season recap as a story ([380fdfd](https://github.com/Pyxels/gebites/commit/380fdfde083b079acc92a00f48cf83cb0e4ba133))
* **server:** follow players and push their runs that claim land ([657b3d6](https://github.com/Pyxels/gebites/commit/657b3d6ccd40060fc1c8bfee30a9487c6499ae04))
* **web:** follow players and keep land taken on the map until put away ([3c0c921](https://github.com/Pyxels/gebites/commit/3c0c921128e556537d6c4827920151c1ab7f2796))


### Bug Fixes

* **core:** leave small loops out of a run's loop count ([1df85d3](https://github.com/Pyxels/gebites/commit/1df85d3fdba32f8157f58148597e8095f7ead492))

## [0.16.0](https://github.com/Pyxels/gebites/compare/v0.15.0...v0.16.0) (2026-12-22)


### ⚠ BREAKING CHANGES

* **core:** fill unowned gaps between a runner's own claims

### Features

* **app:** move the map to a run picked in Recent runs ([d557f11](https://github.com/Pyxels/gebites/commit/d557f11e828ee995bcde2f6583b6f10b98759401))
* **app:** show landmark photos in the list and on map markers ([745618d](https://github.com/Pyxels/gebites/commit/745618da43b3853f7a6ecca4c8c71a7b2ced9296))
* **core:** fill unowned gaps between a runner's own claims ([00e9260](https://github.com/Pyxels/gebites/commit/00e926091940b751dfdcd0bb8416ec70968888e1))
* **web:** move the map to a run picked in Recent runs ([7af1698](https://github.com/Pyxels/gebites/commit/7af1698521c463b492df1f60f8ecdf2e6dbe57ac))
* **web:** show landmark photos in the list and on map markers ([4c604b9](https://github.com/Pyxels/gebites/commit/4c604b9ffbe800741732092cf9247dd5b451558e))

## [0.15.0](https://github.com/Pyxels/gebites/compare/v0.14.0...v0.15.0) (2026-12-21)


### Features

* **app:** let a landmark's holder add, replace and remove its photo ([6899d5f](https://github.com/Pyxels/gebites/commit/6899d5fae923fe6f8f969df2fd4c8f12e1d2e535))
* **app:** list recent runs from history ([25d372e](https://github.com/Pyxels/gebites/commit/25d372e9890e2094c2d5bcce68516a8afc4bcdc6))
* **core:** decide which photo a landmark holding shows ([a3e017f](https://github.com/Pyxels/gebites/commit/a3e017f7e768abece44cf547d37aa43cac17a8a3))
* **core:** list the recent runs of everyone for history ([f31c360](https://github.com/Pyxels/gebites/commit/f31c360b0bf8511097cea51947591594756bc31c))
* **feedback:** tell feedback admins about new reports ([ee72b82](https://github.com/Pyxels/gebites/commit/ee72b8256d44148029c7501908dbc80faab3deed))
* **history:** draw claims as coloured bars on the slider ([a20bb63](https://github.com/Pyxels/gebites/commit/a20bb63da5934adbcc41d6bb33771f30500cada1))
* **map:** add a My location button to the home map ([7325759](https://github.com/Pyxels/gebites/commit/7325759090bc5367b4e79b2321ae7130d695f964))
* **map:** count my points and slide a changed rank ([c434484](https://github.com/Pyxels/gebites/commit/c434484380b9c096fe3c0114f7ea088b9d0846f8))
* **map:** fade land that changed hands or aged, and play runs back ([f7f91c9](https://github.com/Pyxels/gebites/commit/f7f91c9fe7648f54afc9867fc4fccf34205c8786))
* **map:** stamp in land the map has not shown yet ([19553bd](https://github.com/Pyxels/gebites/commit/19553bdec425a869e9746122e2b353cc4b0e4437))
* **server:** send recent runs with the history view ([fb31244](https://github.com/Pyxels/gebites/commit/fb312448ea1fcd1bc1e66f2a0490ef2aba572b60))
* **server:** store landmark photos and serve them to holders' devices ([6408a14](https://github.com/Pyxels/gebites/commit/6408a14aea83149a885b0225ed1d75319fef2ed0))
* **web:** draw claims as coloured bars on the history slider ([c921cc0](https://github.com/Pyxels/gebites/commit/c921cc0c25a98250d1f8c527025ef42ac061e8b7))
* **web:** list recent runs from history ([726d064](https://github.com/Pyxels/gebites/commit/726d064007997dd29c912d76fdc18157abd3c06c))
* **web:** show landmark photos and let their holder change them ([64f42e5](https://github.com/Pyxels/gebites/commit/64f42e56200219ef43f0e064f20380896231c8b4))


### Bug Fixes

* **core:** close the loop a spur leads back into ([a5abb07](https://github.com/Pyxels/gebites/commit/a5abb07e1d437aff2beae49193ad58c16a64e05a))


### Performance Improvements

* **server:** extend stories by new claims instead of replaying the log ([a59fd25](https://github.com/Pyxels/gebites/commit/a59fd25173f84d94ea03d4b56ea38aaae200a925))

## [0.14.0](https://github.com/Pyxels/gebites/compare/v0.13.0...v0.14.0) (2026-12-16)


### Features

* **app:** show rejections and tell the proposer ([48eefc1](https://github.com/Pyxels/gebites/commit/48eefc1fb6717f1b8e4f8a342c139769b23fd525))
* **core:** name the claims a player's land-taken notice covers ([d9f3b28](https://github.com/Pyxels/gebites/commit/d9f3b289a3e2bbc5998bba122924db1345087824))
* **core:** reject a landmark proposal on its second no vote ([46432d2](https://github.com/Pyxels/gebites/commit/46432d2ca270966483e636b2b089030d60dd7fc5))
* **server:** reject landmark proposals and push the rejection ([beda5c2](https://github.com/Pyxels/gebites/commit/beda5c268b33cf0aa72ffadb16d63cb61b4b8e51))
* **server:** send my runs without land with my runs ([15ea053](https://github.com/Pyxels/gebites/commit/15ea05396a050ee188f4708062401a104ba3096d))
* **server:** tell a player the land taken since a claim ([db858ae](https://github.com/Pyxels/gebites/commit/db858ae9791bcd22605a7f47b865d0c86e0ade88))
* **web:** close the loop and dispute from an import's summary ([df95b4e](https://github.com/Pyxels/gebites/commit/df95b4e5e1178d15ad84b61cb5bc97563c6cb132))
* **web:** complete How it works as on the phone ([cc62aa1](https://github.com/Pyxels/gebites/commit/cc62aa1bf3d6b06e625cda9bce599cf4fef4e25d))
* **web:** name the runner in a land story whose runner lost the land ([1cc8d30](https://github.com/Pyxels/gebites/commit/1cc8d30f3567415e82749f0a24b2a617762e7581))
* **web:** say on the open map who took land from you ([80f7f65](https://github.com/Pyxels/gebites/commit/80f7f65b4566df5deffd84bc1a85447f7db6d9c5))
* **web:** show a pending proposal on the map from Landmarks ([1513337](https://github.com/Pyxels/gebites/commit/1513337ed0bfc4191b2371da4c88ce1677c40251))
* **web:** show rejections and list my open proposals at the top ([1d14a1c](https://github.com/Pyxels/gebites/commit/1d14a1c1421428567a1fce63ba9b5e0e5c6230e1))


### Bug Fixes

* **web:** tell land taken from the server, as the push says it ([791f671](https://github.com/Pyxels/gebites/commit/791f671c42bb5775b57c9d1114371ca65471c679))

## [0.13.0](https://github.com/Pyxels/gebites/compare/v0.12.0...v0.13.0) (2026-12-15)


### Features

* **app:** cut hints and long texts, show numbers as chips ([5962b51](https://github.com/Pyxels/gebites/commit/5962b515e3bca43398943601c4a9d32a0e4545b8))
* **app:** keep the sync button on the map and show its state ([20a2e4d](https://github.com/Pyxels/gebites/commit/20a2e4d86d45e779ba4a01c6b01deadaa247195a))
* **app:** list my runs from other devices and server imports in My runs ([08ef6e4](https://github.com/Pyxels/gebites/commit/08ef6e46c244ca3a33cc303e20f6e54602dc6425))
* **app:** make the recap, month card, leaderboard and My runs clearer ([560acf9](https://github.com/Pyxels/gebites/commit/560acf94b107a2873c18f23e1dc672368aae6f5c))
* **app:** open my own standings row from the start ([d208538](https://github.com/Pyxels/gebites/commit/d2085381086b728fedfa5609fb7878769b14a84a))
* **app:** rework the map's controls and align standings numbers ([2b837d8](https://github.com/Pyxels/gebites/commit/2b837d8fbedd9a04d8f1518be249beeeecac3127))
* **app:** show a season recap sheet and a new month's card ([d0e8d7c](https://github.com/Pyxels/gebites/commit/d0e8d7cbfe92bfecd7361a87f237eb490483925b))
* **app:** show the source of my runs only on the server and delete them ([d87eb08](https://github.com/Pyxels/gebites/commit/d87eb088d2ea98bc94e01a062277c684e85bff76))
* **app:** turn feedback mode on by default ([cb27631](https://github.com/Pyxels/gebites/commit/cb276319631bd4b037827337cb5e49383d64cf22))
* **core:** carry the aging land, the count of scorers and when a player joined ([85138a5](https://github.com/Pyxels/gebites/commit/85138a5e0d1b4bf6337ab52b40105cdfe6c02196))
* **core:** tell web feedback reports apart ([0a9ecdc](https://github.com/Pyxels/gebites/commit/0a9ecdc627048cfca477dbb4ab92e8235585d347))
* **core:** work out the season recap and the new month's card ([ef6a61c](https://github.com/Pyxels/gebites/commit/ef6a61ce9bf08a8dd765f0e895ba0a24f0af50d9))
* **server:** push notifications to web app players ([0e0d83a](https://github.com/Pyxels/gebites/commit/0e0d83a995b4a50ae7e9a6879f646f8cd28c304f))
* **server:** send the aging land, scorers and join time ([fb33791](https://github.com/Pyxels/gebites/commit/fb3379150ecbc09503dd7fb4bada332901feb7da))
* **server:** serve the season recap and the new month's card to the web app ([5b53cf8](https://github.com/Pyxels/gebites/commit/5b53cf8982f65a9f681f5887488c5409dbb02409))
* **web:** add feedback mode ([c4b4cf4](https://github.com/Pyxels/gebites/commit/c4b4cf456e24359e239e9bf6313767a4a0fc1cd5))
* **web:** cut hints and long texts, show numbers as chips ([21049cf](https://github.com/Pyxels/gebites/commit/21049cf4e158caeb0ec742e32a1bd4bc0ab7bbe2))
* **web:** keep the sync button on the map and show its state ([fd442a2](https://github.com/Pyxels/gebites/commit/fd442a2a8a20e812ea56ecea56df727a1b9abafa))
* **web:** match the app's recap, month card, leaderboard and runs ([dd623a2](https://github.com/Pyxels/gebites/commit/dd623a21ebc508a6b77040ba68094efae855f6e2))
* **web:** open my own standings row from the start ([629a027](https://github.com/Pyxels/gebites/commit/629a027eb7fcdeb0febc39887758e0606cdbb14c))
* **web:** rework the map's controls and align standings numbers ([42e9a4c](https://github.com/Pyxels/gebites/commit/42e9a4c5479ca5542fc430386be9e1ae8b704bd3))
* **web:** show the season recap and the new month's card ([64a5599](https://github.com/Pyxels/gebites/commit/64a559953033d037fe4e8926a14643dd775ee858))
* **web:** turn on notifications and open what they are about ([f54d89d](https://github.com/Pyxels/gebites/commit/f54d89d3b8c5ccefd17e9cb30ecc315201e8aab4))


### Bug Fixes

* **app:** align the numbers in a standings breakdown ([1758683](https://github.com/Pyxels/gebites/commit/1758683c53b58eb5aa3a031cf53dc08e10f55432))
* **app:** keep last month's recap for another phone of a player, open my land from it ([08a00ba](https://github.com/Pyxels/gebites/commit/08a00baa92d94e72c8351679cd08bedb1297a1bf))
* **app:** say on which day land ages, not from which ([fcfe141](https://github.com/Pyxels/gebites/commit/fcfe1410922187f56db3fd81953c7aafa381c2b6))
* **app:** shorten the source and deletion lines of a run ([49b2d85](https://github.com/Pyxels/gebites/commit/49b2d85b7be1f4647627855117eb4d8a141f2a34))
* **app:** show each fact once and match the web app ([4dad7d1](https://github.com/Pyxels/gebites/commit/4dad7d1be5c7f3ff04703b2ded6b2746ef2c1c70))
* **core:** always encode whether a recap and month card are mine, say when a registered player joined ([4362a43](https://github.com/Pyxels/gebites/commit/4362a4311a1236ef330285af46cade7e608fb0a1))
* **server:** tell a new device when its player joined ([0627076](https://github.com/Pyxels/gebites/commit/0627076a0d950e2ef053ffda5f5b361ad35f27f4))
* **web:** align the numbers in a standings breakdown ([3111a87](https://github.com/Pyxels/gebites/commit/3111a8756c9edaeac4e4efe89e55c9ddc4c712b7))
* **web:** drop the "Deletable until" line of a run ([e882335](https://github.com/Pyxels/gebites/commit/e882335ae85307344ba0f479e87415d7ee7b7208))
* **web:** say on which day land ages, not from which ([0c36004](https://github.com/Pyxels/gebites/commit/0c360041c481fba012af6c3b4fe315ff3530f73d))
* **web:** show each fact once and match the Android app ([6af3ea0](https://github.com/Pyxels/gebites/commit/6af3ea05850cf171ece29943fbb05ee60289a59c))
* **web:** show the new month's card and open the recap by itself ([46fdd3b](https://github.com/Pyxels/gebites/commit/46fdd3bcb3e4aa53a852c0f942448c80c2fa578e))

## [0.12.0](https://github.com/Pyxels/gebites/compare/v0.11.0...v0.12.0) (2026-12-15)


### ⚠ BREAKING CHANGES

* **core:** replay gives different land, so apps before 0.12.0 cannot follow the server.
* **core:** older apps count points without aging and bonuses, so the server now serves apps from 0.12.0 on.

### Features

* **api:** tell the stories of land, players, runs and the past for the web app ([532d3b7](https://github.com/Pyxels/gebites/commit/532d3b7f976e1171f45d55e97c5fceb185fb1ffb))
* **app:** show aging and bonuses as colored chips and load a new phone's map at once ([4dc0aaa](https://github.com/Pyxels/gebites/commit/4dc0aaa3e31dc36230606c9ecc68326ccb654cc7))
* **app:** show aging, bonuses and point breakdowns, keep Garmin keys in one place ([233e738](https://github.com/Pyxels/gebites/commit/233e73806450496779daeaf4e9297b4f14244416))
* **core:** age land and pay group and steal bonuses ([29c9bbe](https://github.com/Pyxels/gebites/commit/29c9bbeefd2fe99f514411c5f2d3f871358a8bfe))
* **core:** give thin GPS strips along a claim's edge to the claim ([d64244f](https://github.com/Pyxels/gebites/commit/d64244f75766d931525facbaa9477d45f5e11c57))
* **core:** pay no steal bonus between partners and absorb the last GPS slivers ([30256e4](https://github.com/Pyxels/gebites/commit/30256e4713977346b0da274fbaaec2e210a0f192))
* **core:** talk to Polar AccessLink ([5b4730f](https://github.com/Pyxels/gebites/commit/5b4730fd7cf015aa7c1e3b9f8af262f7d2c74b20))
* **imports:** accept imports up to 7 days after the run ([f782f62](https://github.com/Pyxels/gebites/commit/f782f624352e0ea4db7c24321b111db4af3e9e1d))
* **nix:** configure Polar on the server ([cb59bc2](https://github.com/Pyxels/gebites/commit/cb59bc27d3a95c27508ac2fccbe03672bec4d486))
* **server:** fetch Garmin runs for players who hand the server their key ([a21b8a2](https://github.com/Pyxels/gebites/commit/a21b8a2bd0275e1fb468ad3655032a9ca087224d))
* **server:** fetch Polar runs for players who connect their account ([6633f86](https://github.com/Pyxels/gebites/commit/6633f869b150bacd1a96ad7a0317ca548d87b956))
* **web:** connect Polar and list its runs on the Import screen ([5060e6f](https://github.com/Pyxels/gebites/commit/5060e6fa81d91b9b279e4af55138bab3aed567c7))
* **web:** let the server fetch Garmin runs for web players ([69f3df2](https://github.com/Pyxels/gebites/commit/69f3df2c98299ebcdd80180c59477eb68873ef3f))
* **web:** show aging and bonuses as colored chips ([8a65c76](https://github.com/Pyxels/gebites/commit/8a65c76dd8de5fa009256f5aa22fbf07e34abece))
* **web:** show aging, group and steal bonuses and where points come from ([37809bc](https://github.com/Pyxels/gebites/commit/37809bc26a9da350011376c938c50d73a753d280))
* **web:** tell the stories of land, players and runs, and replay the past ([2b8cbef](https://github.com/Pyxels/gebites/commit/2b8cbeff5b5b6e72beb8ed12d1409beec5dca9cc))


### Bug Fixes

* **app:** keep the map readable at large font sizes and hide zeros while it loads ([afaf390](https://github.com/Pyxels/gebites/commit/afaf39049cd74d0b465ce2685aba45ecd93a5c8c))

## [0.11.0](https://github.com/Pyxels/gebites/compare/v0.10.0...v0.11.0) (2026-12-14)


### Features

* **api:** add a view of the world and a GPX preview for the web app ([f42fb2a](https://github.com/Pyxels/gebites/commit/f42fb2a2da7d3b686bad593706f30e8abd9cfe63))
* **api:** let a player add and sign out devices ([3d313fd](https://github.com/Pyxels/gebites/commit/3d313fd682bb238961351948863f563f8254bb0d))
* **app:** add devices and joining with a code from another device ([f5de36b](https://github.com/Pyxels/gebites/commit/f5de36bf947b597ed2c566df529b323a9a65e24a))
* **web:** add the web app for iPhone players ([f273c21](https://github.com/Pyxels/gebites/commit/f273c21447414eb820adb7e804c07479c51b6224))
* **web:** play from a computer and join with a code from another device ([647c194](https://github.com/Pyxels/gebites/commit/647c194a5dc2cc8a9b9738fa4143487527b0b1e5))
* **web:** show points with tenths and the landmark bonus in the standings ([574c06f](https://github.com/Pyxels/gebites/commit/574c06fc29ed89be6c282c86127fcfe9b7d15e49))

## [0.10.0](https://github.com/Pyxels/gebites/compare/v0.9.0...v0.10.0) (2026-12-11)


### Features

* **core:** snapshot a replayed world ([6e288e9](https://github.com/Pyxels/gebites/commit/6e288e948bd061319df36238bea0a978467bca25))
* **landmarks:** show a proposal on the map from its preview ([6ed79d2](https://github.com/Pyxels/gebites/commit/6ed79d23a29ba7224488f1462725ff4df6735414))


### Bug Fixes

* **import:** count the gaps between an import's segments as pauses ([7b3db07](https://github.com/Pyxels/gebites/commit/7b3db07e76ac541af1c7ca3f9c343ccc5360ae00))
* **import:** skip a Garmin activity only when the phone recorded it too ([795e917](https://github.com/Pyxels/gebites/commit/795e917310d9ddd3c462d58cd1c7472b8a9b7daf))
* **map:** take a badge's initial as one whole character ([375db8f](https://github.com/Pyxels/gebites/commit/375db8fd5141987c2be2ac812d9b17682723e771))
* **run:** ask before a run interrupted long ago records on ([294117e](https://github.com/Pyxels/gebites/commit/294117e28dfd222cfd2ae16ce7279deea3c538dd))
* **sync:** back off a run the server keeps answering with an error ([4e8abb4](https://github.com/Pyxels/gebites/commit/4e8abb4d3b97ba325436d488109e488c901225da))
* **sync:** keep only claims and link events the phone could replay ([7bf07fd](https://github.com/Pyxels/gebites/commit/7bf07fd05c9584eb804068206383ce90fa1598c4))
* **sync:** send feedback while a claim the phone cannot replay fails the sync ([153fb46](https://github.com/Pyxels/gebites/commit/153fb46ea38989f04a9ef266950d08eaf3fad301))


### Performance Improvements

* **app:** keep the world snapshot across updates that replay the same ([ff73c01](https://github.com/Pyxels/gebites/commit/ff73c0124aa6faff695164348b737bad7d94d63f))
* **app:** start from the world snapshot ([7425b75](https://github.com/Pyxels/gebites/commit/7425b75edc1e771e32986d169b48368cd52fa5e9))
* **map:** build the lines of my runs off the main thread ([5b5c427](https://github.com/Pyxels/gebites/commit/5b5c427f384d4b1c8d81ccec4b76022547f17d28))
* **runs:** drop the points of old runs the server holds ([630c779](https://github.com/Pyxels/gebites/commit/630c77912ea1d35bff06ab9b51f9081cc03d71c3))
* **runs:** keep the runs without their points and read a route when needed ([724bd03](https://github.com/Pyxels/gebites/commit/724bd03eee06670f4f9b74d80293548c4596390b))

## [0.9.0](https://github.com/Pyxels/gebites/compare/v0.8.0...v0.9.0) (2026-12-10)


### Features

* **map:** show co-owned landmarks in slices of every holder's colour ([2ebdf83](https://github.com/Pyxels/gebites/commit/2ebdf83b545be1419a4d39b7fd55045be2cf4808))
* **runs:** open other players' runs and hop between runs on the map ([835653b](https://github.com/Pyxels/gebites/commit/835653bf60af386ca8ab4b43556f2d6b148a7e37))
* **standings:** show the landmark bonus held next to each row's land ([592058c](https://github.com/Pyxels/gebites/commit/592058c17d33dcc49185d7da77df8e8e24f8c32b))
* **standings:** switch the season graph between points and land ([5fcff5e](https://github.com/Pyxels/gebites/commit/5fcff5e6fae76097e88c4655c9c0d8797dff0cf8))

## [0.8.0](https://github.com/Pyxels/gebites/compare/v0.7.0...v0.8.0) (2026-12-09)


### Features

* **api:** serve any player's run track ([3a12101](https://github.com/Pyxels/gebites/commit/3a12101e789a120e17fbb1398e89fceeb8ddbdd0))
* **map:** draw the picked run's track in the player view ([54856e4](https://github.com/Pyxels/gebites/commit/54856e4ef4d8a27cefe8118805211faf0329b434))
* **map:** highlight a run picked in a player view as in its detail ([56ebe56](https://github.com/Pyxels/gebites/commit/56ebe563221faebd03ce88e1ea53c8dbba9d3c84))


### Bug Fixes

* **map:** frame a picked run's whole land and hide own extras over it ([1cec9a4](https://github.com/Pyxels/gebites/commit/1cec9a4478f1cc9997eb087ebe91e49af279e796))

## [0.7.0](https://github.com/Pyxels/gebites/compare/v0.6.0...v0.7.0) (2026-12-09)


### Features

* **api:** close a run's loop by hand ([ad4771b](https://github.com/Pyxels/gebites/commit/ad4771b97f131206b4524d8c5051a7bb628b08a6))
* **loop:** close a run's loop with a straight line back to its start ([e0c5de8](https://github.com/Pyxels/gebites/commit/e0c5de82d7d54c75611aa1db562e891f0ba335bf))
* **runs:** close a run's loop from its summary and detail ([daa7930](https://github.com/Pyxels/gebites/commit/daa79300cc43bd4b228223d44e4eaa2b04e70931))


### Bug Fixes

* **runs:** frame the summary above its card and name the closing only when closed ([69cf110](https://github.com/Pyxels/gebites/commit/69cf110239a48cbd7dcdaab97601e0de30406f81))
* **runs:** offer closing a loop only from server 0.7.0 on ([c3bfc16](https://github.com/Pyxels/gebites/commit/c3bfc16d046a8f0f32cd0f8602f9e2d80553d451))

## [0.6.0](https://github.com/Pyxels/gebites/compare/v0.5.0...v0.6.0) (2026-12-08)


### Features

* **map:** list the land others took in the player view ([3aa3cbf](https://github.com/Pyxels/gebites/commit/3aa3cbfa50f6d260d05dd7a42d18155efb486be0))

## [0.5.0](https://github.com/Pyxels/gebites/compare/v0.4.1...v0.5.0) (2026-12-08)


### ⚠ BREAKING CHANGES

* **api:** add landmarks that score a bonus for whoever holds them

### Features

* **api:** add landmarks that score a bonus for whoever holds them ([791a29f](https://github.com/Pyxels/gebites/commit/791a29fd27b333c3762927dfa61f8b25591976c8))
* **history:** mark claims on the slider and step between them ([08f7c17](https://github.com/Pyxels/gebites/commit/08f7c176f5a67a98fc9d81541c66c4f2b2fddd22))
* **landmarks:** give a landmark to the nearest land within 25 m ([10f6b5c](https://github.com/Pyxels/gebites/commit/10f6b5cbc7c31444136a87f4cb45aecad2b5e7bc))
* **landmarks:** list landmarks and vote on proposals ([9e79186](https://github.com/Pyxels/gebites/commit/9e79186d0cc22f94489876d48b403e23e8a30cda))
* **landmarks:** propose a landmark from the map ([d1a1b27](https://github.com/Pyxels/gebites/commit/d1a1b279bc8138ca986e04c415b6c6eab3f80706))
* **map:** open a player's view from their badge or standings row ([d7875ba](https://github.com/Pyxels/gebites/commit/d7875bab3b3754e6edd638713a9b7c6979b3a716))
* **map:** show landmarks in their holder's colour ([1c53f3d](https://github.com/Pyxels/gebites/commit/1c53f3de1105c6315535190847b03b25943ae774))
* **standings:** graph each player's points over the month ([7d457d0](https://github.com/Pyxels/gebites/commit/7d457d0a27bbb78264d27b67e2dcef6b0dde5b88))


### Bug Fixes

* **map:** leave the lost-land dashes off land borders ([8c5a91d](https://github.com/Pyxels/gebites/commit/8c5a91d43564a6c434ea3232c3bea144d4a341a4))

## [0.4.1](https://github.com/Pyxels/gebites/compare/v0.4.0...v0.4.1) (2026-12-08)


### Bug Fixes

* **map:** outline land in its owner's colour, newest claim on top ([5a4e9ef](https://github.com/Pyxels/gebites/commit/5a4e9ef0230debc132e3856b4b4b79d53366b84a))

## [0.4.0](https://github.com/Pyxels/gebites/compare/v0.3.0...v0.4.0) (2026-12-08)


### Features

* **import:** import a deleted run again after a confirmation ([c79f6be](https://github.com/Pyxels/gebites/commit/c79f6be8534ea7652b42189677249c6b8748dbde))
* **loop:** close loops within 50 m and across pauses resumed in place ([0888285](https://github.com/Pyxels/gebites/commit/08882850d1b807ea47099accd92c0d76cae3c1ac))

## [0.3.0](https://github.com/Pyxels/gebites/compare/v0.2.0...v0.3.0) (2026-12-07)


### Features

* **app:** Garmin Connect import engine ([ce8d50b](https://github.com/Pyxels/gebites/commit/ce8d50b45d39f4d134bc128c254bddd7643aedd0))
* **app:** Garmin Connect import in settings and import ([84dcdfa](https://github.com/Pyxels/gebites/commit/84dcdfa45a348f2c058954e6631bdc7de5722730))
* **core:** FIT decoder ([d63c2dd](https://github.com/Pyxels/gebites/commit/d63c2dda7681e397898124dc61adeb52a1d0420d))
* **map:** readable land, calm badges and a camera that stays ([cf34b61](https://github.com/Pyxels/gebites/commit/cf34b6163bb6a84618c8f76d476d14f0d5745d12))
* **nixos:** backups, memory limits, sandbox and a VM test ([63cdbb0](https://github.com/Pyxels/gebites/commit/63cdbb054595692da392143882acc2cc927a347b))
* **onboarding:** explain the game and ask for notifications in context ([1e50253](https://github.com/Pyxels/gebites/commit/1e5025351a99dcec73ff12859cd419f14ee5ef64))
* **season:** final after a 48 hour grace, with a wrap-up ([7d5df55](https://github.com/Pyxels/gebites/commit/7d5df55220d7c10981eda4f6582dc541aaf1fba7))
* **server:** safe link events, invite limits, admin command ([90fa2a8](https://github.com/Pyxels/gebites/commit/90fa2a8fdcb8cede940292eb6ccf3d7cf999a5df))
* **ui:** clearer colours, quieter notices and an accessible app ([610c69c](https://github.com/Pyxels/gebites/commit/610c69c377e4bc0dc829a81d6781c40bca64d324))


### Bug Fixes

* **app:** harden Garmin checks against errors and keystore failures ([528f066](https://github.com/Pyxels/gebites/commit/528f066fa046e461c5d7d65bfe6a93c31f812e93))
* **app:** survive bad data, show failed syncs and check imports ([04ddc28](https://github.com/Pyxels/gebites/commit/04ddc28623e383b5f86ffff42db48c03baa7156e))
* **runs:** show joint runs fully and forget runs deleted elsewhere ([3369c31](https://github.com/Pyxels/gebites/commit/3369c314d481d34e7e9acc616bfb32e930385523))

## [0.2.0](https://github.com/Pyxels/gebites/compare/v0.1.0...v0.2.0) (2026-12-06)


### Features

* **history:** scrub the map through time ([ddbed1e](https://github.com/Pyxels/gebites/commit/ddbed1e0317b4b0d99f9fff04baa275af64cf2cf))
* **map:** tap land to see its story and mark land lost lately ([b610f32](https://github.com/Pyxels/gebites/commit/b610f32ea860890d6c0f7397de3ebd5e6fab81ac))
* **runs:** show a run's detail from My runs ([90b8c4f](https://github.com/Pyxels/gebites/commit/90b8c4ff7debb5b6744be665df0a4ec384931059))
* **score:** show one decimal below 10 points ([a9250d5](https://github.com/Pyxels/gebites/commit/a9250d54698674812e2a581776deab8b489e8898))
* **settings:** move account, runs, recording and feedback into Settings ([723b6fc](https://github.com/Pyxels/gebites/commit/723b6fca7dc1c6cd8e8f969f5c585268f73d5d98))
* **ui:** ask for unrestricted battery and keep headers clear ([5f8d584](https://github.com/Pyxels/gebites/commit/5f8d5845646d195b6848a2c8d13865bfeb5cbfa9))
* **version:** tell players about updates and block outdated apps ([88d5fb3](https://github.com/Pyxels/gebites/commit/88d5fb3b91628e419181e671bed66b3ba0a43f01))


### Bug Fixes

* **core:** collapse name whitespace without a Unicode regex flag ([e7d4d18](https://github.com/Pyxels/gebites/commit/e7d4d1882ea1b05b753aa7cf858c390b967a876c))
* **runs:** frame run details safely and keep map badges current ([1ccb95f](https://github.com/Pyxels/gebites/commit/1ccb95f2b5f42f441c091bb127885a38edc35e74))

## 0.1.0 (2026-12-06)


### Features

* **claim:** detect closed loops and claim the enclosed land on a local map ([2aed037](https://github.com/Pyxels/gebites/commit/2aed0370ba49b4624f7134d969d4feafce6e3f24))
* **feedback:** send feedback reports to the server ([1fb4727](https://github.com/Pyxels/gebites/commit/1fb47270ba7c704cdac6ffad29935ce0af21b4be))
* **import:** import fresh runs from GPX files and Health Connect ([465e47f](https://github.com/Pyxels/gebites/commit/465e47ffadc757688ea32bf09a95e281f51b87e2))
* **joint:** join runs by mutual consent ([385a48f](https://github.com/Pyxels/gebites/commit/385a48f36425e823a0e419c3a9d242b7d48c5af5))
* **joint:** share land of runs run together ([a8da758](https://github.com/Pyxels/gebites/commit/a8da7584c44f2c6eede936551d2959466feb880d))
* **notify:** sync in the background and tell players when their land is taken ([c228b51](https://github.com/Pyxels/gebites/commit/c228b5189053012ac4c596d7e82ce990426b8c0b))
* **players:** allow shared colours and changing your colour ([f37ea20](https://github.com/Pyxels/gebites/commit/f37ea20f9dec02a45716381e6a356cb6980a9dcd))
* **polish:** filter GPS noise, add pause and resume, sign release APKs ([dab7736](https://github.com/Pyxels/gebites/commit/dab7736fdbd9daf618f88e61e795f6639a10969a))
* **record:** record runs with GPS in a foreground service and show them on the Board map ([494aa47](https://github.com/Pyxels/gebites/commit/494aa47d07b758f4082ea04b2138f19bbf736cea))
* **runs:** let players delete their own runs ([9865397](https://github.com/Pyxels/gebites/commit/9865397e596a2f65cefab75c9b390e70110be5b5))
* **run:** warn about battery limits, report interrupted runs, break gaps ([49c61ca](https://github.com/Pyxels/gebites/commit/49c61ca426e5c2618d1f3d51f511a870caed42e5))
* **score:** cut seasons at midnight Berlin time ([f6ad0d3](https://github.com/Pyxels/gebites/commit/f6ad0d3c3d1562c961fdbf3dc2f28fbd1b3ee7fd))
* **score:** score held land per minute in monthly seasons with standings and history ([35035f7](https://github.com/Pyxels/gebites/commit/35035f7ca7d5ec4c779ca04f3295d48d2be4a7a1))
* **world:** share one contested world through a Ktor server with invite-code join ([d8bf1e3](https://github.com/Pyxels/gebites/commit/d8bf1e3e087546ed11a12f748f2dc53ca80061a1))


### Bug Fixes

* **server:** rate limit invite codes by the real client address ([c0d3727](https://github.com/Pyxels/gebites/commit/c0d37278a6342b4795faac2b70176d018b45c263))
* **server:** require a token to list players ([0082731](https://github.com/Pyxels/gebites/commit/0082731980b05135a4fc48e4a7d13996aa11223a))
