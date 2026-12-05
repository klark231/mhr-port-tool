# MHR Port Tool for Android

Turns Monster Hunter Rise **PC** mods into a Switch `.pak` (`re_chunk_000.pak.patch_NNN.pak`), on the phone.

Based on **MHR Port Tool by Silver KA**, rebuilt from scratch as a native Android app by **Klark231**. The output is
the same as the original byte for byte; `core/test` checks that on every build.

## What it does

- Open a `.zip` or `.rar` (RAR5) mod: pick it in the app, or *Open with* / *Share* it from a file manager,
  browser or chat app.
- The mod is read as soon as it's picked: files, textures, materials, models, prefabs, the weapon model it
  replaces and any option folders (*Option Red*, *Alt colour*…). Options that matter are pre-filled:
  - **Option folders**: main files only, or main + one option.
  - **Layered weapon**: shows the model the mod replaces (with its in-game name) and lets you pick another
    weapon of the same type to put it on, searchable by name, model number or weapon ID. Great Sword,
    Long Sword and Charge Blade mods can also move between those three types (experimental: only the main
    mesh and its material move). Defender / Champion / Guardian models are flagged.
  - **PC prefabs** are dropped by default (they don't work on the Switch); models in custom folders are moved
    to the standard folder their prefab points at, paths inside materials included.
  - **Patch number**: the next free number is suggested after each save.
- Textures (`.tex.28`) are converted to the Switch layout. With the 2K limit on (default), textures over 2048
  lose their largest mip level instead of being re-encoded.
- Save the `.pak` anywhere or share it straight to another app. The log shows every file and what happened to it.
- English, Español, Bahasa Indonesia, 简体中文. Weapon and weapon type names follow the app's language with the
  game's own translations (Spanish: Spain or Latin America by your phone's region; Indonesian uses English, the
  game has no Indonesian). CI fetches them from [MHRice](https://mhrise.mhrice.info) (`tools/weapon_names.py`).
- Light / dark / wallpaper colours and your own background photo.

## Building

CI builds a signed release APK on every push to `main` and attaches it to the GitHub release of the version
in `VERSION` (a rebuild replaces it; bump `VERSION` for a new release).

First time, from Termux in this folder:

```sh
sh termux-setup.sh
```

It makes the GitHub repo, sets the signing secrets from `~/.mhr-port-tool` (makes a key there if there isn't
one; back it up, updates need the same key), pushes, waits for the build and drops the APK in
`Download/mhr-port-tool`.

The porter itself is plain Java in `core/src` (no Android in it). On any desktop JVM:

```sh
sh core/test/run_tests.sh                                   # known results
java -cp <classes> io.github.klark231.mhrport.core.Tests --port mod.zip out.pak dst=105 prefab
```

Translations live in `i18n/*.py`. After changing one, run `python3 i18n/gen.py` to rewrite the `strings.xml`
files. CI fails if they're out of sync.

## License

Copyright (C) 2026 Klark231. Original tool and port method by Silver KA.

GPLv3. Unofficial, not made or endorsed by Capcom. Keep backups of your mods.
