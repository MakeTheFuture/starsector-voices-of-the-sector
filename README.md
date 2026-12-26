# Voices of the Sector (v0.4.1)

![Voices of the Sector banner](https://raw.githubusercontent.com/MakeTheFuture/starsector-voices-of-the-sector/main/assets/banner.png)

<p align="center"><b>Every voice in the Sector, finally heard.</b></p>

Spoken dialog and accessibility for **Starsector 0.98.5a-RC10** by **MakeTheFuture** (MIT License). Settings are easiest with **LunaLib**, which is optional.

Voices of the Sector has two halves, and both matter equally:

- **Voiceover** reads the game's dialog out loud. A Narrator tells the story, and every character you talk to speaks their own lines in their own voice.
- **Vision Impaired Mode** is made for blind and visually impaired players. It says who you are talking to, reads your choices aloud, and reads the choice under your mouse.

All the voices are made on your own PC by a **Voice Engine** that runs in its own window next to the game. Nothing is sent over the internet while you play.

> **Why I made this**
>
> I built Voices of the Sector to bring full voiceover to this fantastic game. I also wanted to add proper accessibility features, so that I could share Starsector with my friend who has a vision impairment.

---

## Demo videos

- [Voiceover and character voices](https://github.com/MakeTheFuture/starsector-voices-of-the-sector/releases/download/v0.4.0/01_voiceover_and_character_voices.mp4)
- [Vision Impaired Mode](https://github.com/MakeTheFuture/starsector-voices-of-the-sector/releases/download/v0.4.0/02_vision_impaired_mode.mp4)

Both videos are also on the [Releases page](https://github.com/MakeTheFuture/starsector-voices-of-the-sector/releases), together with the mod download.

---

## Voiceover

### 57 voices, made for the Starsector universe

Voices of the Sector comes with **57 distinct built-in voices**:

| Group | Count | Examples |
| :--- | :---: | :--- |
| **Narrators** you can choose from | 5 | Sector Narrator, Calm Female, Gritty Veteran, Ship AI, Noir Spacer |
| **Named story characters** | 21 | High Hegemon Baikal Daud, Warlord Kanta, Supreme Executor Philip Andrada, Archcurate Jaspis, CEO Artemisia Sun, Alviss Sebestyen |
| **Faction and role voices** | 31 | Hegemony officers, Tri-Tachyon executives, Persean aristocrats, Sindrian officers, Luddic faithful, Luddic Path zealots, pirate raiders, independent spacers and scholars, and the Alpha, Beta, Gamma and Omega AI cores |

Each faction voice and each named character was crafted by studying Starsector's story, faction lore and character history. A Hegemony officer sounds like someone raised in a strict navy, a Tri-Tachyon executive sounds polished and corporate, a Luddic Path zealot sounds fervent, and a pirate raider sounds rough and dangerous. The goal is simple: every faction and every character should feel true to the Starsector universe.

- **Pick your own Narrator.** Choose any of the 5 Narrator voices in the **Voices** tab of the mod settings. Click one to hear a short sample straight away, even from the main menu.
- **The Narrator and the characters take turns.** The Narrator reads the story and action text, and quoted speech is spoken by the character who says it, in their own voice.
- **The same person always sounds the same.** A character keeps their voice across your whole campaign.
- **Lore pronunciations.** Names such as Hegemony, Tri-Tachyon, Persean and Sebestyen are pronounced properly. The on-screen text never changes. You can add your own to the pronunciation list, `sidecar/config/pronunciations.json`, in the Voice Engine folder.

### Floating Voice Player

A small bar at the top of the dialog gives you:

- **Pause** and **Stop**
- **-5s** and **+5s** to jump back or forward
- **Replay**, with a small **v** list of the last 10 spoken lines so you can hear any of them again
- **Skip** to move on to the next line
- **Speed** from 0.25x to 2.00x, with the voices still sounding natural
- **Ignore v**, with **Quiet for This Dialog** at the top, **Ignore** for a line you never want to hear again, and the list of ignored lines
- **Mute**
- A clickable progress bar

Hotkeys: `Alt+P` Pause, `Alt+S` Stop, `Alt+Left/Right` -5s/+5s, `Alt+R` Replay, `Alt+N` Skip, `Alt+M` Mute, `Alt+I` Ignore, `Alt+C` Choices (Vision Impaired Mode only).

**Reading the Floating Voice Player**

The top-left of the bar shows who is speaking, and the line underneath is the status line, which tells you what the player is doing. On the right, the timer shows how far into the line you are and how long the line is, for example `0:04 / 0:11`.

- **Speaker name:** names whoever is talking, such as the Narrator or the character on the line. Before anyone has spoken, it reads `Voiceover`.
- **Status line:**
  - `Idle`: nothing is being spoken right now.
  - `Generating...`: the line is being prepared.
  - `Playing`: the line is being spoken. The status turns green while a voice is talking.
  - `Playing (Cached)`: the line is being spoken from a saved copy, so it starts straight away.
  - `Paused`: the line is paused.
  - `Creating voice for ... (first time only)`: a voice is being made for the first time, for example `Creating voice for Enki Ortega... (first time only)`. This only happens once for that voice.
  - `Voice Engine is busy...`: the line has been waiting a while because the Voice Engine is still working.
  - `Voice Engine Offline`, in red: the Voice Engine is not running. The game carries on normally.
  - `Timed Out`, in red: the line took too long to arrive.
  - `(+N queued)` after the status, for example `Playing (+2 queued)`, means more lines are waiting their turn to be spoken.
- **Progress bar:** while a line is being prepared, a small block slides back and forth along the bar at the bottom, so you can see that something is still happening. Once the line starts, the bar fills as the line plays, and you can click it to jump to another spot.
- **First button:** it reads `Play` when nothing is playing and `Pause` while a line is being spoken. While a line is still being prepared, it reads `Retry`, and clicking it starts preparing that line again. After `Timed Out` or `Voice Engine Offline`, it reads `Play`, and clicking it plays the most recent line again.
- **Mute and Unmute:** `Mute` silences the voices. While they are muted, the button reads `Unmute`, and clicking it brings the voices back.
- **Ignore and Unignore:** `Ignore` silences the line on screen, so you never hear that line again. If the line on screen is one you have already ignored, the button reads `Unignore`. Clicking it undoes the ignore in one click and plays the line again.
- **Undoing ignored lines:** click the small **v** next to **Ignore** to see the list of lines you have ignored, newest first. Each ignored line has an `[x]` button that removes just that line from the list, so you can hear it again. **Clear All** at the bottom of the list removes every ignored line at once.

### Ship Radio Effect (optional, on by default)

When someone talks to you over a **ship hail or a comm transmission**, their voice gets a subtle cockpit-radio sound, like a message coming over the ship's speakers. Face-to-face conversations, for example in a bar, sound normal, and the Narrator is never affected.

It turns off automatically while **Vision Impaired Mode** is on, so every word stays as clear as possible. You can switch it off completely in the **Voices** tab.

### Lower Music While Speaking (on by default)

The game music gently lowers while a voice is speaking and comes back up when it stops, so dialog is easy to follow. You can turn it off in the **General** tab.

### Other voiceover touches

- Long paragraphs are read a sentence or two at a time, and the next lines are prepared while the current one plays.
- The line you just clicked ("Leave", "Go back", ...) is not read back to you.
- Repeated fleet and system status lines are skipped. You can turn this off in the settings.
- Money is spoken the short way: "You have 1,048,494¢ available." becomes "You have 1 million credits available."
- If a line is still being prepared, the player tells you what is happening, for example "Creating voice for (name)... (first time only)".

---

## Vision Impaired Mode

Vision Impaired Mode is made for blind and visually impaired players, including people with central vision loss. It is **off by default**.

- **Quick switch.** Press **F7** anywhere in the campaign to turn Vision Impaired Mode on or off. The Narrator says "Vision Impaired Mode on" or "Vision Impaired Mode off", and a short message appears on screen and on the floating player, so you know even with the sound off. You can pick a different key in the **Accessibility** tab (**Quick Switch Key**).
- **Say Who You Are Talking To.** When a new character comes on the line, the Narrator announces them as faction, role and name, for example "Hegemony Station Commander Hesperus Charm". When nobody is there, it names the place instead.
- **Read Choices Automatically.** Once the dialog text has finished, the numbered choices are read aloud ("Your choices. Option 1: ... Option 2: ..."). Greyed-out choices are read with "unavailable".
- **Read Choice Under Mouse.** Resting the mouse on a choice reads it straight away.
- **Confirm Chosen Option.** After you click a choice, you hear "You chose: ..." so you know what was picked.
- **Show Choices Button.** A **Choices** button on the floating player (or `Alt+C`) reads all the choices again at any time.
- **Windows on top of the conversation.** When the **Comm Directory** opens, it is read aloud, place first ("Comm Directory, Jangala. Base Commander, ..."), and resting the mouse on a person reads their role and name. "Are you sure?" windows have their warning read aloud, and their buttons are read when you rest the mouse on them.
- **Tutorial and hint popups.** The game's hint popups are read aloud. If "Don't show this again" is ticked, you also hear "This hint won't be shown again in the future."

### Choose What Gets Read Aloud

The **Accessibility** tab has a **Choose What Gets Read Aloud** section with its own on/off switch for each part: **Say Who You Are Talking To**, **Read Choices Automatically**, **Read Choice Under Mouse**, **Confirm Chosen Option** and **Show Choices Button**. They are all on by default, and the **F7** quick switch still turns every part on or off at once.

---

## What you need

| | |
| :--- | :--- |
| **Game** | Starsector `0.98.5a-RC10` |
| **Graphics card** | NVIDIA card. 6 GB or more of video memory is recommended for Quality; Fast / Low VRAM uses less |
| **Disk space** | About 8 GB free for first-time setup, the voice models and saved lines |
| **Memory** | 16 GB of RAM recommended |
| **Internet** | Needed once, for the first-time setup |
| **Settings** | LunaLib is optional, but needed to change the mod settings in the game |

---

## Quick start (Windows)

1. Extract `VoicesOfTheSector-0.4.1-0.98.5a-RC10.zip` into your Starsector `mods` folder, so you end up with `mods\VoicesOfTheSector`.
2. Start the Voice Engine by running:
   ```
   mods\VoicesOfTheSector\sidecar\start_voice_engine.bat
   ```
3. Wait for the **Voice Engine READY** line in its window.
4. Enable **Voices of the Sector** in the Starsector launcher and open any dialog.

If the Voice Engine is not running, the player shows **Voice Engine Offline** and the game carries on normally.

### First-time setup

The very first time you start the Voice Engine, it downloads what it needs to make the voices on your PC. This happens only once.

| Voice Quality | Download | Time on a ~50 Mbps connection |
| :--- | :--- | :--- |
| **Quality (1.7B)**, the default | About 6.5 GB | About 15 to 20 minutes |
| **Fast / Low VRAM (0.6B)** | About 4.2 GB | About 10 to 12 minutes |

- You can leave the window alone while it works. It tells you what it is doing.
- After that, later starts only take a short moment to get ready.
- The Voice Engine runs in a normal window. You can close it whenever you like, and you can delete the mod folder to remove everything it set up.
- If you pick Fast / Low VRAM after installing with Quality, the smaller voice model is downloaded the first time it is needed.

Tips:

- Leave the Voice Engine window open while you play. Close it when you are done.
- A voice that is not ready-made takes a few extra seconds the very first time it speaks, while it is prepared. After that it is instant.
- If you update the mod, close and restart the Voice Engine so it uses the new version.

---

## Which graphics card, which Voice Quality?

| Generation | Example cards | Suggested Voice Quality |
| :--- | :--- | :--- |
| GTX 16 series | GTX 1650 / GTX 1660 | **Fast / Low VRAM (0.6B)** |
| RTX 20 series | RTX 2060 | **Quality (1.7B)** with 6 GB or more, otherwise Fast / Low VRAM |
| RTX 30 series | RTX 3060 | **Quality (1.7B)** |
| RTX 40 series | RTX 4060 | **Quality (1.7B)** |
| RTX 50 series | RTX 5060 | **Quality (1.7B)** |

These are common mid-range cards from each generation, based on the Steam Hardware Survey. Stronger cards in the same generation are fine with Quality too. If speech ever feels slow to start, or the game stutters while voices play, try **Fast / Low VRAM (0.6B)**.

---

## Upgrading from an earlier version

> **Important:** If you are upgrading from an earlier version, close the Voice Engine, run `sidecar\reset_voice_engine.bat` and pick **option 1 (clear cached voice clips)** once. This stops old saved clips from being replayed. The lines are simply made again the next time they are needed. If the Voice Engine itself will not start or keeps failing, run the same file and pick **option 2 (Reinstall Voice Engine)** instead. This removes the Voice Engine's setup, and the next time you start it, it sets itself up again from scratch, which takes a few minutes. Your saves and your ignored lines are not touched.

Then replace the old mod folder with the new one and start the Voice Engine again.

---

## Settings

With LunaLib, the mod settings have four tabs:

- **General:** voices on or off, read new dialog automatically, Narrator reads the story, skip fleet and system status lines, floating player, voice volume, Lower Music While Speaking.
- **Voices:** Narrator Voice, Voice Quality, Ship Radio Effect.
- **Accessibility:** Vision Impaired Mode, Quick Switch Key, and Choose What Gets Read Aloud.
- **Advanced:** Voice Engine address, detailed log.

---

## AI use disclosure

- **Voices and audio:** all speech is made on your own PC by the Qwen3-TTS models (`Qwen3-TTS-12Hz-1.7B` VoiceDesign and Base, and `Qwen3-TTS-12Hz-0.6B` Base). These are standard, openly released models with no additional training data.
- **Art:** the mod icon and banner art were made with AI image tools.
- **Code:** parts of the code were written with AI assistance.

<details>
<summary><b>Technical details and credits</b></summary>

- [docs/TECHNICAL.md](docs/TECHNICAL.md): for under-the-hood architecture, Audio Cache details and developer notes.
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md): credits for the projects this mod uses, including Qwen3-TTS (Apache-2.0), faster-qwen3-tts (MIT), PyTorch and LunaLib (CC-BY-4.0).

</details>

## Changelog

### 0.4.1

- **Internal cleanup.** The mod's code now lives under the `com.makethefuture.voicesofthesector` package name. Nothing changes in the game, and existing saves and ignored lines keep working.

### 0.4.0

- **Voice Quality.** Choose **Quality (1.7B)** for the richest voices, or **Fast / Low VRAM (0.6B)** for older graphics cards, in the **Voices** tab of the mod settings.
- **Ready-made character voices.** The mod can come with ready-made voices for the Narrators and the main faction voices, so those voices are ready the first time they speak.
- **Ship Radio Effect (optional).** Ship hails and comm transmissions can get a subtle cockpit-radio sound. It is never used for the Narrator, and it turns off automatically in Vision Impaired Mode.
- **Lower Music While Speaking.** The game music gently drops while a voice is talking and comes back up as soon as it stops.
- **Quiet for This Dialog.** A new choice at the top of the **Ignore v** list. It silences the voices for the current conversation only, and they come back for the next one.
- **Tutorial and hint popups are read aloud** in Vision Impaired Mode. If "Don't show this again" is ticked, you also hear "This hint won't be shown again in the future."
- **Automatic Audio Cache tidy-up.** Saved voice audio is kept under 500 MB. When it grows past that, the clips you have not heard for the longest time are removed.
- **Pronunciation changes take effect straight away.** If the pronunciation list changes, old saved clips are no longer replayed, so you hear the new pronunciation.
- **Cleaner first-time setup** for the Voice Engine on NVIDIA graphics cards.

## Building from source

Compile `src/` with JDK 17 against Starsector's game jars, then package the compiled classes into `jars/VoicesOfTheSector.jar`. The Voice Engine lives in `sidecar/` and uses pinned Python package versions in `sidecar/constraints.txt`. More developer notes are in [docs/TECHNICAL.md](docs/TECHNICAL.md).

## License

MIT License. See [LICENSE](LICENSE). The full source code is included in the `src/` folder.

---

If you enjoy the mod and want to support my work, you can do so on [Ko-fi](https://ko-fi.com/makethefuture).
