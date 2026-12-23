# ModCast

**Play Minecraft Java with all its mods from a phone, a tablet, a console, another PC, or from inside Minecraft Bedrock.**

ModCast does not convert mods. The real Minecraft Java runs on your PC with the CurseForge or Modrinth mods you installed. ModCast sends its picture and sound to the device you play on, and sends your controls back. The game is identical because it is the same game.

![A machine from the Create mod with the Jade tooltip, played in a browser](images/browser-create-and-jade.jpg)

> **Early version.** Several parts are written but have never been tried with a real game or device. [What has been tested](#what-has-been-tested) says which ones.

## Two ways to play

| | How | Works on |
|---|---|---|
| **In a browser** | Open the address shown on the PC, type a 6-digit code | Phones, tablets, other PCs, Xbox (Edge) |
| **Inside Bedrock** | Join a Bedrock server: the Java game appears on a large screen made of maps, with its sounds | Anything that runs Minecraft Bedrock |

The browser is the smoothest way. The PC and the device must be on the same network.

![The JEI item list, in a browser](images/browser-jei.jpg)

## Install

You need Windows and your usual Minecraft Java.

**[Download ModCast for Windows](https://github.com/Wyze3306/ModCast/releases/latest/download/ModCast-windows.zip)**, extract the whole zip, then open `ModCast.exe`. Java is already inside.

The app is not signed, so Windows may show "Windows protected your PC". If you trust the download, choose "More info", then "Run anyway". You can also [build it yourself](#build-it-yourself).

1. ModCast opens a page on the PC with the address, a QR code and the access code.
2. Start Minecraft Java as usual (CurseForge, Modrinth, Prism, official launcher). ModCast finds it by itself, and nothing has to be installed in the game.
3. On the other device, scan the QR code and type the access code.

If a device cannot reach the PC, the Windows firewall is the usual reason. A button on the page allows ModCast for your local network only.

### From Minecraft Bedrock

- **PC, phone, tablet:** add a server with the address of the PC and port `19132`.
- **Xbox, PlayStation, Switch:** ModCast announces itself as a game on the local network, so look under Play first. Close Minecraft Bedrock on the PC, because it uses the same network port. If it is not there, [BedrockConnect](https://github.com/Pugmatt/BedrockConnect) lets a console join a server by address.

Sneak and open the inventory to show the menu with the keys of your mods.

On first join, Bedrock offers to download the sounds of your game. ModCast builds that pack on your PC from your own Minecraft and mods: about 110 MB for 1.21.1, without music. Music can be added from the ModCast page.

### Options

Add them after `ModCast.exe`:

| Option | Effect | Default |
|---|---|---|
| `--web-port=` | Browser port | 8090 |
| `--bedrock-port=` | Bedrock port | 19132 |
| `--fps=` | Target frames per second in Bedrock | 30 |
| `--columns=` `--rows=` | Size of the map screen | 9 and 5 |
| `--preview` | Join from Minecraft Preview instead of the normal Bedrock | |
| `--attach=no` | Do not look for Minecraft automatically | |
| `--no-code` | No access code: **anyone on the network can play on your PC** | |

## What has been tested

| Part | State |
|---|---|
| Browser, NeoForge 1.21.1 with Create, JEI and Jade: menus, world, mouse, keyboard, sound | Tested, works |
| Browser, Minecraft 1.8.8 without mods: menus, world, inventory, chat | Tested, works |
| Finding the running game without installing anything in it | Tested, works |
| Windows app: starts, finds a game that is already open, shows it | Tested with a small stand-in game |
| Touch controls | Tested with simulated touches, not on a real phone |
| Bedrock: showing the real Java title screen | Tested in Minecraft Preview |
| Bedrock: keyboard controls | Tested in Minecraft Preview with a stand-in game |
| Bedrock sound: recognising the sounds of the game | Tested on 300 sounds of 1.21.1, all recognised; volume and direction checked with LWJGL 3 |
| Bedrock sound: hearing them in Bedrock | **Not tested** |
| Bedrock: actually playing a modded game, mouse aiming, access code, key menu | **Not tested** |
| Minecraft 1.13 to 26.2, other than 1.21.1 | Same code as 1.21.1, **not tested** |
| Minecraft 26.3 and later (SDL) | Written, **never run** |
| Forge, Fabric, Quilt | **Not tested** |
| Gamepads, real phones, Xbox, PlayStation, Switch | **Not tested** |

![The Minecraft Java title screen shown inside Minecraft Bedrock](images/bedrock-java-title-screen.jpg)

## How it works

- **`agent/`** is a Java agent that hooks LWJGL, the library Minecraft uses for its window, keyboard, mouse and sound. It never touches Minecraft or the mods, and changes nothing on disk. It has three adapters: LWJGL 2 (1.12 and earlier), GLFW (1.13 to 26.2) and SDL (26.3 and later).
- **`server/`** receives the picture and sound and shares them through a web page (WebSocket) and a Bedrock server.
- **Sound in Bedrock:** OpenAL only sees raw samples, not names. ModCast compares their length and loudness with the sound files of your game to find the right one, then asks Bedrock to play it from the pack, at the same volume and from the same direction.

## Build it yourself

You need a JDK 21.

```
git clone https://github.com/Wyze3306/ModCast.git
cd ModCast
gradlew.bat :server:windowsApp
server\build\app\ModCast\ModCast.exe
```

## Security

Whoever can use ModCast controls your Minecraft. Keep it on your local network and do not open its ports to the Internet. The code changes after 5 wrong tries, and the settings page can only be opened on the PC.

## Credits

- Bedrock data (items, entities): [GeyserMC](https://geysermc.org), MIT licence, text in `server/src/main/resources/bedrock/LICENSE-GeyserMC.txt`
- Bedrock protocol: [CloudburstMC](https://github.com/CloudburstMC/Protocol)
- Bytecode changes: [ASM](https://asm.ow2.io)
- Reading Ogg Vorbis files: [JOrbis](http://www.jcraft.com/jorbis/), LGPL

ModCast is released under the [MIT licence](LICENSE). The libraries it uses are listed in [licenses](licenses/README.md).

NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT. You need to own Minecraft Java: the game is not included.
