# Third-Party Notices

Voices of the Sector is released under the MIT License (see `LICENSE`).
It uses the projects below. None of them are bundled inside the mod download:
the Voice Engine downloads its Python packages and voice models the first time it is set up,
and LunaLib is a separate mod that players install themselves.

## Voice models

| Project | Used for | License | Link |
| --- | --- | --- | --- |
| Qwen3-TTS (`Qwen/Qwen3-TTS-12Hz-1.7B-VoiceDesign`, `Qwen/Qwen3-TTS-12Hz-1.7B-Base`, `Qwen/Qwen3-TTS-12Hz-0.6B-Base`) | Creating and speaking the character voices, on your own PC | Apache-2.0 | https://github.com/QwenLM/Qwen3-TTS |

## Voice Engine (Python)

| Project | Used for | License | Link |
| --- | --- | --- | --- |
| faster-qwen3-tts | Faster voice generation | MIT | https://github.com/andimarafioti/faster-qwen3-tts |
| PyTorch | Runs the voice models on the graphics card | BSD-3-Clause | https://pytorch.org |
| Hugging Face Transformers | Model support used by Qwen3-TTS | Apache-2.0 | https://github.com/huggingface/transformers |
| FastAPI | Local connection between the game and the Voice Engine | MIT | https://github.com/fastapi/fastapi |
| Uvicorn | Runs the Voice Engine locally | BSD-3-Clause | https://www.uvicorn.org |
| Pydantic | Checks requests sent to the Voice Engine | MIT | https://github.com/pydantic/pydantic |
| NumPy | Audio processing | BSD-3-Clause | https://numpy.org |
| SciPy | Ship Radio Effect audio filter | BSD-3-Clause | https://scipy.org |
| SoundFile / libsndfile | Saving voice audio files | BSD-3-Clause / LGPL-2.1 | https://github.com/bastibe/python-soundfile |
| uv | First-time setup of the Voice Engine | MIT / Apache-2.0 | https://github.com/astral-sh/uv |

## Game mod

| Project | Used for | License | Link |
| --- | --- | --- | --- |
| LunaLib by Lukas04 | In-game settings menu | CC-BY-4.0 | https://fractalsoftworks.com/forum/index.php?topic=25658.0 |

Starsector is developed by Fractal Softworks. Voices of the Sector is an unofficial fan mod and is not affiliated with Fractal Softworks.

Thank you to the authors of all these projects.
