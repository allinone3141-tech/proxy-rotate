# Proxy Rotate : guide d'installation

Le but : les personnes utilisent ton proxy et changent l'IP **sans jamais voir ton compte Majest**.

```
Téléphone (app Proxy Rotate)  ──►  Ton serveur Google (gratuit)  ──►  Majest
   bulle « Changer l'IP »             garde ton identifiant Majest       proxy
   infos du proxy à jour              vérifie le code de la personne
```

Quand Majest change le mot de passe du proxy, ou le proxy entier, **tu n'as rien à faire** :
l'app récupère les nouvelles infos toute seule et la bulle devient orange pour prévenir la personne.

## Deux façons d'utiliser l'app

| Lien collé dans l'app | Changer l'IP | Infos du proxy à jour | Si le proxy change |
|---|---|---|---|
| **Lien de rotation direct** (`https://i.fxdx.in/actionlinks/do/changeip/…`) | ✅ | ❌ | il faut envoyer le nouveau lien |
| **Lien du serveur** (`…/exec?key=CODE`, étapes ci-dessous) | ✅ | ✅ automatique | rien à faire |

Le lien direct marche tout de suite, sans serveur : colle-le, touche **Enregistrer le lien**, puis **Afficher la bulle**.
Le lien de rotation de chaque proxy se trouve dans Majest : connecte-toi dans Chrome, puis ouvre
`https://www.majestapi.com/api/proxy/moi`. C'est le champ `rotateLink`.

---

## Étape 1 : mettre le serveur en ligne (une seule fois, environ 10 min)

1. **Change d'abord ton mot de passe Majest** s'il a été partagé quelque part.
2. Va sur **https://script.google.com** avec ton compte Google, puis clique sur **Nouveau projet**.
3. Efface le contenu de l'éditeur et colle **tout** le fichier `serveur/Code.gs`. Enregistre (icône disquette).
4. Clique sur la roue dentée **Paramètres du projet**, descends à **Propriétés du script**, puis
   **Ajouter une propriété du script**. Ajoute :

   | Propriété     | Valeur                                         |
   |---------------|------------------------------------------------|
   | `MAJEST_USER` | ton identifiant Majest                         |
   | `MAJEST_PASS` | ton mot de passe Majest                        |
   | `CODES`       | un code par personne, ex. `ali:K7f9Qx2mZt, sara:P0qq81zzWe` |

   Pour inventer un code : reviens dans l'éditeur, choisis la fonction `genererCode` en haut,
   puis clique sur **Exécuter**. Le code s'affiche en bas. Il faut 6 caractères minimum.
5. **Tester** : dans l'éditeur, choisis la fonction `tester` puis **Exécuter**.
   - La première fois, Google demande une autorisation. Clique sur **Examiner les autorisations**, choisis ton compte,
     puis **Paramètres avancés** et **Accéder au projet (non sécurisé)**, puis **Autoriser**.
     C'est normal pour un script personnel.
   - En bas doivent s'afficher `"ok": true` et les infos du proxy. Ce test ne change **pas** l'IP.
6. **Publier** : clique sur **Déployer**, puis **Nouveau déploiement**, puis la roue dentée, puis **Application Web**.
   - Exécuter en tant que : **Moi**
   - Qui a accès : **Tout le monde**
   - Clique sur **Déployer**, puis copie l'**URL de l'application Web** (elle finit par `/exec`).

## Étape 2 : préparer le lien de chaque personne

Lien d'accès = URL de l'application Web + `?key=` + le code de la personne :

```
https://script.google.com/macros/s/AKfy.........../exec?key=K7f9Qx2mZt
```

Pour vérifier, ouvre ce lien dans ton navigateur : tu dois voir `"ok":true` et les infos du proxy.

## Étape 3 : installer l'app sur le téléphone de la personne

1. Envoie-lui `ProxyRotate.apk` (WhatsApp, Telegram, Drive…) **et** son lien d'accès.
2. Sur le téléphone, elle ouvre l'APK. Android demande d'autoriser l'installation d'applis inconnues : elle accepte.
   Si Play Protect avertit que l'application est inconnue, elle choisit **Installer quand même**.
3. Dans l'app :
   1. elle colle le lien, puis touche **Enregistrer le lien**. Un message vert s'affiche ;
   2. elle touche **Autoriser l'affichage par-dessus les apps**, active « Proxy Rotate », puis revient dans l'app ;
   3. elle touche **Afficher la bulle**.
4. La bulle apparaît au bord droit de l'écran :
   - **la petite flèche** : la toucher affiche ou masque la bulle, la glisser vers le haut ou le bas la déplace ;
   - **Changer l'IP** : change l'IP. Ensuite, le bouton affiche « Attends 1:59 » jusqu'à ce qu'un nouveau changement soit possible ;
   - **flèche orange** ou message orange : les infos du proxy ont changé. Elle touche le message, voit
     les nouvelles infos et les recopie dans son app de proxy.
   - Pour enlever la bulle : dans l'app, **Masquer la bulle**, ou depuis la notification « Bulle proxy active ».

> L'app ne fait pas passer le téléphone par le proxy. La personne garde son app de proxy habituelle :
> Proxy Rotate sert à **changer l'IP** et à **donner les bonnes infos** (boutons « Copier »).

---

## Questions fréquentes

**Le proxy ou son mot de passe change : dois-je refaire l'APK ?**
Non. Avec le lien du serveur, l'app vérifie toutes les 10 minutes, et à chaque ouverture de la bulle.

**Comment ajouter ou retirer quelqu'un ?**
Dans Apps Script, va dans **Paramètres du projet** puis **Propriétés du script** et modifie `CODES`.
Retirer le code d'une personne lui coupe l'accès au bouton et aux infos tout de suite.
Elle peut toutefois garder en mémoire les infos du proxy qu'elle a déjà vues : demande un nouveau proxy à Majest si besoin.

**Je change mon mot de passe Majest ?**
Mets le nouveau dans la propriété `MAJEST_PASS`. Rien d'autre à changer, ni lien, ni APK.

**Message « double authentification (2FA) » dans l'app ?**
Le serveur ne sait pas taper un code 2FA. Il faut un compte Majest sans 2FA pour le serveur.

**Je modifie `Code.gs` plus tard ?**
Clique sur **Déployer**, puis **Gérer les déploiements**, puis le crayon, puis **Version : Nouvelle version** et **Déployer**.
L'URL reste la même, les liens restent valables.
Attention : un « Nouveau déploiement » crée une **nouvelle URL**, et les anciens liens ne marcheraient plus.

**Plusieurs personnes sur le même proxy ?**
Un proxy n'a qu'une IP à la fois : si l'une change l'IP, tout le monde change d'IP en même temps.
Il faut ensuite attendre 2 minutes avant le changement suivant (limite du fournisseur).

---

## Pour modifier l'app elle-même (facultatif)

Le dossier `android/` est le code source. Ouvre-le dans **Android Studio**, puis lance **Build** et
**Generate App Bundles or APKs**, puis **APK**. La signature se configure dans `android/keystore.properties`
(non inclus dans le dépôt : il contient les mots de passe de la clé).

**Garde précieusement la clé de signature (`android/keystore/` et `android/keystore.properties`) hors de GitHub.**
Sans elle, une nouvelle version de l'app ne pourra pas s'installer par-dessus l'ancienne : il faudrait
désinstaller puis réinstaller.
