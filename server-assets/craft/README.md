# Pictures of vehicles for the Travel film

The web server delivers this folder as `/craft/`. It is outside every Gradle module, so no app, JAR, build or test contains it.

- `manifest.json`: the picture of each ICAO type and of each rough class, with its size in the film.
- `<key>-<hash>.webp`: 384 × 384, transparent, seen from above with the nose up. The hash is the start of the SHA-256 of the file, so a file never changes under the same name.

To change or add a picture, edit `scripts/craft/render-craft.py` and `scripts/craft/pack-craft.py`, then run by hand (about 15 seconds for each picture on four cores):

```
python3 -m venv /tmp/craft && /tmp/craft/bin/pip install bpy==5.3.1 numpy pillow
/tmp/craft/bin/python scripts/craft/render-craft.py /tmp/craft-out
python3 scripts/craft/pack-craft.py /tmp/craft-out server-assets/craft
```

Look at every new picture on a dark and a bright ground. Then delete the stale files that the last command names.
