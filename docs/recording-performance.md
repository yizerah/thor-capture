# Recording performance

How much of its stated limit the video chip of each device needs for a recording at the original size, with nothing but the recording running.

> [!NOTE]
> These numbers are calculated, not measured. They cover only the video chip, which games hardly use, so they show whether a device can keep up with the recording, not how much a game slows down. Games and recording share the graphics chip, processor and memory, which this table does not include.

| Device | Screens | 30 fps | 45 fps | 60 fps | 120 fps |
|---|---|---|---|---|---|
| **AYN Thor** | both | 12 % | 19 % | 25 % | 🟡 50 % |
| &emsp;1920×1080 | top | 6 % | 9 % | 13 % | 25 % |
| &emsp;1240×1080 | bottom | 4 % | 6 % | 8 % | – |
| **AYN Thor Lite** ¹ | both | 23 % | 35 % | 47 % | 🔴 94 % |
| &emsp;1920×1080 | top | 12 % | 18 % | 24 % | 47 % |
| &emsp;1240×1080 | bottom | 8 % | 12 % | 15 % | – |
| **Retroid Pocket Duo** | both | 24 % | 36 % | 47 % | 🔴 95 % |
| &emsp;1920×1080 | top | 13 % | 19 % | 25 % | 🟡 50 % |
| &emsp;1280×960 | bottom | 7 % | 11 % | 15 % | – |
| **Retroid Pocket Duo Lite Plus** | both | 24 % | 36 % | 47 % | – |
| &emsp;1920×1080 | top | 13 % | 19 % | 25 % | – |
| &emsp;1280×960 | bottom | 7 % | 11 % | 15 % | – |
| **Retroid Pocket Duo Lite** ² | both | 47 % | 🟡 71 % | 🔴 94 % | – |
| &emsp;1920×1080 | top | 25 % | 38 % | 🟡 50 % | – |
| &emsp;1280×960 | bottom | 15 % | 22 % | 29 % | – |
| **Anbernic RG DDS** | both | 10 % | 15 % | 20 % | – |
| &emsp;1200×720 | top | 5 % | 7 % | 10 % | – |
| &emsp;960×720 | bottom | 4 % | 6 % | 8 % | – |
| **Anbernic RG DS** | both | 15 % | 22 % | 29 % | – |
| &emsp;640×480 | top | 7 % | 11 % | 15 % | – |
| &emsp;640×480 | bottom | 7 % | 11 % | 15 % | – |

🟡 50 % or more, 🔴 80 % or more of the limit.

The limits (16×16 blocks per second for H.264) come from the chip makers' own configuration files: 3,916,800 for the Thor, 1,944,000 for the Duo and Duo Lite Plus, 979,200 for the Duo Lite and 2,073,600 for the Thor Lite and RG DDS. The RG DS has the lowest, 489,600 (from the data sheet of its chip: 1080p at 60 fps), but its pictures are also the smallest. The real speed can be different.

- 120 fps is only for devices whose top screen runs at 120 Hz. Recording the bottom screen alone goes up to 60 fps.
- A smaller resolution lightens this work. Compared with the original size, 720p needs about 45 % and 480p about 20 % on the Thor, 480p about 45 % and 360p about 25 % on the RG DDS, and 360p about 55 % on the RG DS.

¹ Files for this chip give two limits; the lower one is used here. With the higher one the Thor Lite is equal to the Thor.
² From the file for the chip family, not from the device. A measurement of the same chip under Linux was slower than its limit, so the real share is likely higher than shown.
