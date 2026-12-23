# Passerelle

**Jouer à Minecraft Java, avec tous ses mods, depuis un téléphone, une tablette, une Xbox, un autre PC… ou depuis Minecraft Bedrock.**

Passerelle ne convertit pas les mods. Le vrai Minecraft Java tourne sur ton PC, avec les mods CurseForge ou Modrinth que tu as installés, et Passerelle envoie son image et son son à l'appareil sur lequel tu joues, puis lui renvoie tes touches. Le jeu est donc identique : c'est le même.

![Une machine du mod Create et la bulle du mod Jade, jouées dans un navigateur](images/navigateur-create-et-jade.jpg)

> **Projet en cours, pas encore terminé.** Le tableau « Où ça en est » dit ce qui a vraiment été essayé et ce qui ne l'a pas été.

![Les objets listés par le mod JEI, dans le navigateur](images/navigateur-jei.jpg)

## Deux façons de jouer

| | Comment | Pour qui |
|---|---|---|
| **Navigateur** | On ouvre une adresse affichée par le PC, on tape un code à 6 chiffres | Téléphones, tablettes, autres PC, Xbox (Edge) |
| **Dans Bedrock** | On rejoint un serveur Bedrock ; le jeu Java s'affiche sur un grand écran fait de cartes | Tout appareil qui a Minecraft Bedrock |

## Où ça en est

| Élément | État |
|---|---|
| Navigateur, NeoForge 1.21.1 avec Create, JEI et Jade : menus, monde, souris, clavier, son | Essayé, marche |
| Commandes tactiles | Essayées avec des touchers simulés, pas sur un vrai téléphone |
| S'accrocher tout seul au jeu, sans rien installer dedans | Essayé, marche |
| Minecraft 1.8.8 sans mod : menus, monde, inventaire, discussion | Essayé, marche ; vitesse pas encore mesurée au calme |
| Minecraft 1.13 à 26.2 | Même code que la 1.21.1, les autres versions ne sont pas essayées |
| Minecraft 26.3 et plus (SDL) | Écrit, **jamais lancé** |
| Bedrock : affichage du vrai écran titre Java et commandes au clavier | Essayé avec Minecraft Preview, commandes essayées avec un faux jeu |
| Bedrock : jouer pour de bon au jeu moddé, viser à la souris, code d'accès, menu des touches | **Pas essayé** |
| Forge, Fabric, Quilt | **Pas essayés** |
| Manette, vraie Xbox, PS5, Switch | **Pas essayés** |
| Son dans Bedrock | Pas fait (le son passe par le navigateur ou le PC) |

![L'écran titre de Minecraft Java affiché dans Minecraft Bedrock](images/bedrock-ecran-titre-java.jpg)

## Installer

Il faut Windows, un **JDK 21** (pas un simple JRE : Passerelle se sert de l'outil d'accroche du JDK) et ton Minecraft Java habituel.

```
git clone https://github.com/Wyze3306/Passerelle.git
cd Passerelle
gradlew.bat :serveur:installDist
serveur\build\install\passerelle\bin\passerelle.bat
```

1. La page « Passerelle » s'ouvre sur le PC, avec l'adresse, un QR code et le code à 6 chiffres.
2. Lance ton Minecraft Java comme d'habitude (CurseForge, Modrinth, Prism, lanceur officiel). Passerelle s'y accroche seul.
3. Sur l'autre appareil, connecté au même réseau, scanne le QR code et tape le code.

Si l'appareil ne trouve pas le PC, c'est en général le pare-feu de Windows : un bouton de la page l'ouvre pour le réseau local seulement.

Pour jouer depuis Bedrock, ajoute un serveur avec l'adresse du PC et le port `19132`. S'accroupir et ouvrir l'inventaire affiche le menu des touches des mods.

### Réglages

À ajouter après `passerelle.bat` :

| Option | Effet | Par défaut |
|---|---|---|
| `--port-web=` | Port du navigateur | 8090 |
| `--port-bedrock=` | Port Bedrock | 19132 |
| `--ips=` | Images par seconde visées dans Bedrock | 30 |
| `--colonnes=` `--lignes=` | Taille de l'écran de cartes | 9 et 5 |
| `--accroche=non` | Ne pas s'accrocher tout seul | |
| `--sans-code` | Pas de code d'accès : **toute personne du réseau peut jouer sur ton PC** | |

Avec Minecraft Preview, définir d'abord `JAVA_OPTS=-Dpasserelle.preview=true`.

## Comment ça marche

- **`agent/`** : un agent Java qui s'accroche à LWJGL, la bibliothèque que Minecraft utilise pour la fenêtre, le clavier, la souris et le son. Il ne touche ni à Minecraft ni aux mods, et rien n'est modifié sur le disque. Trois adaptateurs : LWJGL 2 (1.12 et avant), GLFW (1.13 à 26.2), SDL (26.3 et plus).
- **`serveur/`** : reçoit l'image et le son, et les distribue par une page web (WebSocket) et par un serveur Bedrock.

## Sécurité

Quelqu'un qui a accès à Passerelle contrôle ton Minecraft. Garde-le sur ton réseau local : n'ouvre pas ses ports sur Internet. Le code change après 5 essais ratés, et la page de réglages n'est accessible que depuis le PC.

## Crédits

- Données Bedrock (objets, entités) : [GeyserMC](https://geysermc.org), licence MIT, texte dans `serveur/src/main/resources/bedrock/LICENCE-GeyserMC.txt`.
- Protocole Bedrock : [CloudburstMC](https://github.com/CloudburstMC/Protocol).
- Modification du bytecode : [ASM](https://asm.ow2.io).

Projet indépendant, sans lien avec Mojang ni Microsoft. Il faut posséder Minecraft Java : le jeu n'est pas fourni ici.
