# Recording performance

How much of its stated limit the video chip of each device needs for a recording at the original size, with nothing but the recording running.

> [!NOTE]
> These numbers are calculated, not measured. They cover only the video chip, which games hardly use, so they show whether a device can keep up with the recording, not how much a game slows down. Games and recording share the graphics chip, processor and memory, which this table does not include: see [the measurements](#measured-on-the-ayn-thor-thor-capture-v111) for that.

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


The limits (16×16 blocks per second for H.264) come from the chip makers' own configuration files: 3,916,800 for the Thor, 1,944,000 for the Duo and Duo Lite Plus, 979,200 for the Duo Lite and 2,073,600 for the Thor Lite and RG DDS. The RG DS has the lowest, 489,600 (from the data sheet of its chip: 1080p at 60 fps), but its pictures are also the smallest. The real speed can be different.

- 120 fps is only for devices whose top screen runs at 120 Hz. Recording the bottom screen alone goes up to 60 fps.
- A smaller resolution lightens this work. Compared with the original size, 720p needs about 45 % and 480p about 20 % on the Thor, 480p about 45 % and 360p about 25 % on the RG DDS, and 360p about 55 % on the RG DS.

¹ Files for this chip give two limits; the lower one is used here. With the higher one the Thor Lite is equal to the Thor.
² From the file for the chip family, not from the device. A measurement of the same chip under Linux was slower than its limit, so the real share is likely higher than shown.

## Measured on the AYN Thor (Thor Capture v1.1.1)

How much a recording slows down what is running, and how much of it is missing from the video. Measured with 3DMark, which uses the graphics chip fully, and with a test program that draws a picture of a chosen weight.

| Running app | Recording | Frame rate (loss) | Missing frames from the video |
|---|---|---|---|
| **3DMark Wild Life** | none | 76 fps | – |
| | top, 60 fps | 65 fps (−15 %) | 3 % |
| | both, 30 fps | 65 fps (−15 %) | 0 % |
| | both, 60 fps | 64 fps (−16 %) | 🟡 14–18 % |
| | both, 120 fps | 64 fps (−16 %) | 🟡 18–22 % |
| **3DMark Wild Life Extreme** | none | 22 fps | – |
| | both, 60 fps | 21 fps (−5 %) | 4 % |
| **Test program, held at 60 fps** | none | 60 fps | – |
| | top, 60 fps | 60 fps | 1–2 % |
| | both, 30 fps | 60 fps | 0 % |
| | both, 60 fps | 60 fps | 0–2 % |
| **Test program, no FPS limit** | none | 88 fps | – |
| | top, 60 fps | 84 fps (−5 %) | 1–2 % |
| | both, 30 fps | 80 fps (−10 %) | 0–1 % |
| | both, 60 fps | 80 fps (−9 %) | 7–10 % |
| | both, 120 fps | 80 fps (−9 %) | 🟡 16–18 % |
| **Test program with a heavier picture** | none | 49 fps | – |
| | both, 60 fps | 46 fps (−5 %) | 🟡 13–23 % |

"Missing" compares the video with the frames the top screen showed, counted up to the frame rate of the recording.

- What is held at 60 fps and leaves the graphics chip some room (here about a quarter) keeps its 60 fps.
- What uses the graphics chip fully slows down. The frame rate of the recording makes little difference, because Android 13 copies every new picture of the screen, no matter how many are saved.
- For a heavy game, 30 fps is the safe choice. If more than about 10 % is missing, the app tells you after the recording.

One Thor with Android 13, AYN's medium performance mode with the smart fan, the top screen at 120 Hz, original size, no sound. Two or more runs each. Real games and other devices will differ.
