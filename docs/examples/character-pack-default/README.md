# Custom character pack example

The existing 32-state `mapping.json` format remains supported for user-created packs. Supply PNG or WebP images in the same folder and edit the relative filename for each state. Several states may reference the same filename.

Built-in art now lives in [agent-art](../../../app/src/main/assets/web/agent-art/). To reuse it in a custom pack, copy the desired files from a character's subfolder and map the 32 logical states to those filenames using `legacyStateEmotes` in the artwork manifest as a guide.

In the app, choose the parent folder in Settings → General → Character packs, refresh, and select your pack. Each image must be PNG or WebP, no larger than 4 MiB or 2048 pixels per dimension. Existing user-selected folders and pack settings are unchanged.
