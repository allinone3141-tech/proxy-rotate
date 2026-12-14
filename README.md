# Proxy Rotate

App Android avec une **bulle flottante** pour changer l'IP d'un proxy depuis n'importe quelle app,
sans donner accès au compte Majest.

- `ProxyRotate.apk` : l'app prête à installer (version 1.2).
- `serveur/Code.gs` : le serveur relais à coller dans Google Apps Script.
- `android/` : le code source de l'app.
- `GUIDE.md` : l'installation pas à pas.

La clé de signature (`android/keystore/`, `android/keystore.properties`) n'est **pas** dans ce dépôt :
garde-la à part, elle est nécessaire pour publier une mise à jour qui s'installe par-dessus l'app.
