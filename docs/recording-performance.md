# Recording performance

How many pictures a recording really holds, what recording costs, and which settings suit which device.

- **AYN Thor:** measured on the device.
- **All other devices:** calculated from the limits of their video chips. None of them has been tested.

## Which setting to choose

| Device | Good choice | Careful with |
|---|---|---|
| AYN Thor | Anything up to 120 fps | |
| AYN Thor Lite, Retroid Pocket Duo | Up to 60 fps with both screens | 120 fps with both screens, which is close to the limit |
| Retroid Pocket Duo Lite Plus, Anbernic RG DDS | Up to 60 fps with both screens | |
| Retroid Pocket Duo Lite | 30 fps with both screens | 45 and 60 fps with both screens at the original size |

- 120 fps is only for devices whose top screen runs at 120 Hz. Recording the bottom screen alone goes up to 60 fps.
- A smaller resolution lightens the work a lot: 720p needs about 45 % and 480p about 20 % of what the original size needs.

## AYN Thor, measured

New pictures per second in the finished video, with something moving on both screens in every picture. A perfect 60 fps recording has 60.

| Top screen | Recording | Screens | New pictures per second (three recordings) |
|---|---|---|---|
| 60 Hz | 30 fps | both | 30.0 (one recording) |
| 60 Hz | 45 fps | both | 44.4 (one recording) |
| 60 Hz | 60 fps | top | 59.1, 59.8, 59.7 |
| 60 Hz | 60 fps | bottom | 59.2, 59.6, 59.6 |
| 60 Hz | 60 fps | both | 58.4, 55.1, 56.8 |
| 120 Hz | 60 fps | top or both | 60.0 (one recording each) |
| 120 Hz | 120 fps | top | 118.3, 118.6, 117.8 |
| 120 Hz | 120 fps | both | 118.6, 118.6, 118.6 |

- With both screens at 60 Hz, the screens themselves slowed down to 56 to 59 pictures per second while recording. With the top screen at 120 Hz they stayed at 119.
- For both screens, the numbers are those of the top screen.

### Does the performance profile matter?

Hardly. 120 fps, average of three recordings each:

| Profile | Top screen | Both screens |
|---|---|---|
| Power saving (CPU and GPU) | 114 | 113 |
| Performance (CPU and GPU) | 113 | 113 |
| Stock, no limits | 116 | 114 |

This comparison was made with a test build just before 1.1.1. The final 1.1.1 reaches 118 to 119 with the performance profile, as in the table above. It was not measured again with the other two.

### What recording costs

- **Graphics chip:** at 120 fps with both screens, about 12 to 20 % of what the chip can do in the chosen profile.
- **Processor:** the recorder uses 12 to 18 % of one core at up to 60 fps and 21 to 25 % at 120 fps.

### How it was measured

- Thor Capture 1.1.1 on Android 13, original size, no sound, about 4 seconds per recording, performance profile.
- On the home screen, **without a game**. A heavy game shares the graphics chip with the recording, so results in games can be worse.

## All devices, calculated

How much of its stated limit the video chip needs at the original size. Near 100 % there is nothing to spare.

| Device | Screens | 30 fps | 45 fps | 60 fps | 120 fps |
|---|---|---|---|---|---|
| AYN Thor | both | 12 % | 19 % | 25 % | 50 % |
| | top | 6 % | 9 % | 13 % | 25 % |
| | bottom | 4 % | 6 % | 8 % | – |
| AYN Thor Lite ¹ | both | 23 % | 35 % | 47 % | 94 % |
| | top | 12 % | 18 % | 24 % | 47 % |
| | bottom | 8 % | 12 % | 15 % | – |
| Retroid Pocket Duo | both | 24 % | 36 % | 47 % | 95 % |
| | top | 13 % | 19 % | 25 % | 50 % |
| | bottom | 7 % | 11 % | 15 % | – |
| Retroid Pocket Duo Lite Plus | both | 24 % | 36 % | 47 % | – |
| | top | 13 % | 19 % | 25 % | – |
| | bottom | 7 % | 11 % | 15 % | – |
| Retroid Pocket Duo Lite ² | both | 47 % | 71 % | 94 % | – |
| | top | 25 % | 38 % | 50 % | – |
| | bottom | 15 % | 22 % | 29 % | – |
| Anbernic RG DDS | both | 10 % | 15 % | 20 % | – |
| | top | 5 % | 7 % | 10 % | – |
| | bottom | 4 % | 6 % | 8 % | – |

The limits (16×16 blocks per second for H.264) come from the chip makers' own configuration files: 3,916,800 for the Thor, 1,944,000 for the Duo and Duo Lite Plus, 979,200 for the Duo Lite and 2,073,600 for the Thor Lite and RG DDS. A stated limit is not a measured speed.

¹ Files for this chip give two limits; the lower one is used here. With the higher one the Thor Lite is equal to the Thor.
² From the file for the chip family, not from the device. A measurement of the same chip under Linux was well below its limit, so be careful with 45 fps as well.
