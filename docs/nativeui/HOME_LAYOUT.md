# Home Dock and App Layout (Milestone 1)

The Home rows are defined in `app/src/main/assets/nativeui/home.json`. The first row is the six-app pinned dock. The two lower rows contain Artemis, Rhenium, built-in Search/Settings/Glass Store actions, iMirror, Downloader, Utilities, and All Apps. The offline Glass Store recommendations are listed in `glass_store_catalog.json` for the store milestone.

Hold OK until the edit prompt appears to enter edit mode. Use the D-pad to choose a destination and press OK to reorder. Hold OK on a different app to create a folder; holding OK over an existing folder adds the app. Press Menu or Back to leave edit mode. Folders launch a filtered app grid and the layout is saved as JSON in the default-profile preference.

SF Pro Text faces are loaded once from `assets/fonts/`. Dock and card text stays on the native canvas path; the blurred backdrop is sampled from the existing 240x135 wallpaper blur, while focus glow and specular rims use prebuilt shaders.
