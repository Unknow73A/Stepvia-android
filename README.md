# Sunstep Studio (Android)

Appli Android du Sunstep Studio 2.0.20. La page du Studio est dans
`app/src/main/assets/www/index.html` (copie exacte de la page en ligne).

- Chaque envoi sur `main` construit l'APK : onglet **Actions**, puis **Releases**.
- Clé personnelle : lancer l'action « Créer ma clé de signature », puis remplir
  les secrets `STUDIO_CLE` et `STUDIO_CLE_MDP` (voir le tuto PDF).
- Sans ces secrets, l'APK est signé avec la clé d'essai du dépôt.
