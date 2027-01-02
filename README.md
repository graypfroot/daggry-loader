# daggry-loader

loads minecraft mods made with [daggry-api](https://github.com/graypfroot/daggry-api). its own loader, not based on fabric or forge, so their mods don't run on it.

**Looking for compatibility with fabric mods?** check out [dagbric](https://github.com/graypfroot/dagbric).

- mods are plain `.java` files, it compiles them when the game starts
- save a mod while playing and the new code is in
- a broken mod gets turned off and named, the rest keeps going
- if minecraft crashes you go back to the menu instead of the desktop
- warns you before opening a world with missing mods
- runs on servers too. players only need it to join if a mod has items or blocks. without it they don't get keys, a mod's own sounds and things drawn on the screen
- about 600 KB, no dependencies

java edition 26.4.1 for now.

## install

on windows, get [daggry-installer.exe](https://github.com/graypfroot/daggry-loader/releases/latest), close the minecraft launcher and press install. then pick daggry in the launcher. mods go in `.minecraft/daggry/mods`.

windows might warn you about it because it isn't signed. if you'd rather not run it, or you're on mac or linux, [do it by hand](https://github.com/graypfroot/daggry-api/blob/main/docs/getting-started.md#install-it-by-hand).

## on a server

put `daggry-loader.jar` next to `server.jar` and your mods with their picture folders in `mods`, then run `java -jar daggry-loader.jar nogui`. needs a java 25 jdk. [more here](https://github.com/graypfroot/daggry-api/blob/main/docs/multiplayer.md).

## build

needs java 25 and minecraft 26.4.1, opened at least once.

```
git clone https://github.com/graypfroot/daggry-api
git clone https://github.com/graypfroot/daggry-loader
cd daggry-loader
java Build.java
```

you get `daggry-loader.jar` in `build`, and on windows the installer too.

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.
