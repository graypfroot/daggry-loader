# daggry-loader

loads minecraft mods made with [daggry-api](https://github.com/graypfroot/daggry-api). its own loader, not based on fabric or forge, so their mods don't run on it.

- mods are plain `.java` files, it compiles them when the game starts
- save a mod while playing and the new code is in
- a broken mod gets turned off and named, the rest keeps going
- if minecraft crashes you go back to the menu instead of the desktop
- warns you before opening a world with missing mods
- about 110 KB, no dependencies

java edition 26.4.1 and singleplayer only for now.

## build

needs java 25 and minecraft 26.4.1, opened at least once.

```
git clone https://github.com/graypfroot/daggry-api
git clone https://github.com/graypfroot/daggry-loader
cd daggry-loader
java Build.java
```

then put `-javaagent:` and the path to `build/daggry-loader.jar` in the jvm arguments of your installation. [the docs](https://github.com/graypfroot/daggry-api/blob/main/docs/getting-started.md) go through it step by step.

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.
