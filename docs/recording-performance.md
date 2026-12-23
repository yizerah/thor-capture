# Recording performance

How much of its stated limit the video chip of each device needs for a recording at the original size, with nothing but the recording running.

> [!NOTE]
> These numbers are calculated, not measured. They cover only the video chip, which games hardly use, so they show whether a device can keep up with the recording, not how much a game slows down. Games and recording share the graphics chip, processor and memory, which this table does not include.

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
| Anbernic RG DS | both | 15 % | 22 % | 29 % | – |
| | top | 7 % | 11 % | 15 % | – |
| | bottom | 7 % | 11 % | 15 % | – |

The limits (16×16 blocks per second for H.264) come from the chip makers' own configuration files: 3,916,800 for the Thor, 1,944,000 for the Duo and Duo Lite Plus, 979,200 for the Duo Lite and 2,073,600 for the Thor Lite and RG DDS. The RG DS has the lowest, 489,600 (from the data sheet of its chip: 1080p at 60 fps), but its pictures are also the smallest. The real speed can be different.

- 120 fps is only for devices whose top screen runs at 120 Hz. Recording the bottom screen alone goes up to 60 fps.
- A smaller resolution lightens this work. On the Thor, 720p needs about 45 % and 480p about 20 % of what the original size needs. The RG DDS is 720p already, so only 480p is lighter there (about 45 %). The RG DS is 480p already, and 720p only makes its files larger.

¹ Files for this chip give two limits; the lower one is used here. With the higher one the Thor Lite is equal to the Thor.
² From the file for the chip family, not from the device. A measurement of the same chip under Linux was slower than its limit, so the real share is likely higher than shown.
