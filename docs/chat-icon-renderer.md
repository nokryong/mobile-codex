# Chat icon renderer

The legacy tag vocabulary originated in [ChatGPT-DCCon-Renderer-Optimized](https://github.com/nokryong/ChatGPT-DCCon-Renderer-Optimized). Built-in artwork now comes from [CodePet](https://github.com/nokryong/CodePet), pinned at dd174c8de850da016f3aa5258608a94c24626536; see [the migration](codepet-artwork-import.md).

Both `[[icon:태그]]` and `[[CODEPET_EMOTE:키]]` render in assistant prose. The 32 legacy states and filename aliases remain compatible with historical conversations. The official ChatGPT WebView image-only route serves bundled GPT artwork without remote Firebase downloads or old cache reads. The app uses GPT, Claude or Gemini art for each corresponding agent. Custom user-selected character packs keep their existing 32-state mapping.

The renderer skips user messages, composer fields and code-like elements. A failed official-web image restores the original token. Native routes validate the origin and only allow known image filenames.

Run `python tools/optimize_chat_icons.py` to verify all 77 source Git blob hashes and image decoding.
