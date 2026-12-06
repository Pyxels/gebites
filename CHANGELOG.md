# Changelog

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
