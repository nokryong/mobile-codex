# CodePet character artwork

Active GPT, Claude and Gemini art is pinned to CodePet dd174c8de850da016f3aa5258608a94c24626536. All 75 emotes and two supplementary GPT resources were imported in phase 1. Phase 2 activates provider-specific art in chat, group participants, invitations, floating chat and ChatGPT web, and uses the imported Live illustration in the voice screen.

The old 32 logical states remain aliases to the new pictures. All 25 new exact tags also work with `[[CODEPET_EMOTE:키]]`. Existing SAF custom packs still use their 32 logical states; unknown or removed agent pack IDs fall back to their provider. The desktop pet sprite sheet is bundled, but desktop sprite-animation UI is outside this mobile rendering stage. Old default images and the Firebase icon lookup are removed; generated images, user files and custom packs are untouched.

Profiles use `01.webp` with the original CodePet crop percentages. The manifest records source paths, Git blob hashes and compatibility mappings. Run `python tools/optimize_chat_icons.py` to verify the imported image hashes and decoding.
