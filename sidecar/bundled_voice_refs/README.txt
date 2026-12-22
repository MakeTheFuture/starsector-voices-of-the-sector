Voices of the Sector - ready-made character voices
=================================================

This folder can hold ready-made voice samples, so the Voice Engine does not have
to create those voices on your PC the first time they speak.

Each voice is a pair of files named after the voice:
  <voice_id>.wav   a short sample of that voice
  <voice_id>.txt   the exact words spoken in that sample

The Voice Engine looks here first. If a voice is not here, it uses a voice it
created earlier (in audio_cache\voice_refs), and only creates a new voice when
neither exists.

Please do not rename or edit these files. Deleting this folder is safe: the
Voice Engine will simply create any missing voices itself the first time they
are needed.
