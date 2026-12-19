# Deploiement de My Addictive

Deux commandes, dans cet ordre.

1. **Frontend + code** (sur le PC, dans le dossier du projet) :

   ```
   git push origin main
   ```

   Vercel republie le site ; le code part aussi sur GitHub pour le serveur.

2. **Backend** (depuis le PC, il se connecte au VPS) :

   ```
   ssh root@76.13.37.17 "cd /opt/myaddictive && git pull && bash deploy/deployer.sh"
   ```

   Compile le backend, redemarre le service `myaddictive`, reconstruit le frontend s'il est servi
   par nginx sur le VPS, puis verifie que l'API repond.

Facultatif, une seule fois : copier les images des articles de l'ancien site sur le VPS
(mot de passe FTP Infomaniak demande a l'ecran) :

```
ssh -t root@76.13.37.17 "bash /opt/myaddictive/deploy/copier-actualites.sh"
```
