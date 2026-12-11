# DansMonChat

Une app Android pour lire [DansTonChat](https://danstonchat.com/). Chaque citation s'affiche comme une conversation, avec ses commentaires. Vous pouvez aussi garder 100 citations pour les lire sans réseau.

Site : [dansmonchat.pages.dev](https://dansmonchat.pages.dev/)

## Installer

Il faut Android 14 ou plus récent.

1. Téléchargez le fichier `.apk` de la [dernière version](../../releases/latest) depuis votre téléphone.
2. Ouvrez-le et touchez **Installer**.

Pour mettre à jour, installez la nouvelle version par-dessus l'ancienne. Vos favoris et vos lectures sont gardés.

## Vie privée

Pas de compte, pas de pub, pas de statistiques. Vos favoris et vos lectures restent sur votre téléphone.

## Compiler

Avec le JDK 21 et le SDK Android 37 :

```sh
./gradlew :app:assembleRelease
```

## Licence

Le code est sous licence [GPL 3](LICENSE). Les polices [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) (OFL 1.1) et [Luciole](https://www.luciole-vision.com/) de Laurent Bourcellier et Jonathan Perez (CC BY 4.0), et certaines [icônes Material](https://github.com/google/material-design-icons) de Google (Apache 2.0), gardent leur propre licence, dans `app/src/main/assets/licenses`.

DansMonChat n'est pas affilié à DansTonChat. Les citations sont celles des contributeurs de DansTonChat, publiées sur danstonchat.com.

Une question ou un problème : ouvrez une [issue](../../issues).
