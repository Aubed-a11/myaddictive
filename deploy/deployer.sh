#!/usr/bin/env bash
# Mise a jour du serveur My Addictive (VPS), en une commande, en root :
#   cd /opt/myaddictive && git pull && bash deploy/deployer.sh
# 1) compile le backend (Spring Boot) et redemarre le service systemd "myaddictive"
# 2) si nginx sert le frontend depuis frontend/dist sur ce serveur, le reconstruit aussi
#    (s'il est publie par Vercel, le "git push" suffit et cette etape est sautee)
# 3) verifie que l'API repond ; sinon affiche les dernieres lignes du journal
set -Eeuo pipefail
cd "$(dirname "$0")/.."
RACINE=$(pwd)
[ -d /opt/node22/bin ] && export PATH=/opt/node22/bin:$PATH
PROPRIO=$(stat -c %U "$RACINE")

echo "== 1/3 Compilation du backend"
cd "$RACINE/backend"
mvn -B -q -DskipTests clean package
chown -R "$PROPRIO":"$PROPRIO" "$RACINE/backend/target" 2>/dev/null || true
mkdir -p "$RACINE/medias/actualites" && chown -R "$PROPRIO":"$PROPRIO" "$RACINE/medias" 2>/dev/null || true
systemctl restart myaddictive

echo "== 2/3 Frontend"
if grep -Rqs "$RACINE/frontend/dist" /etc/nginx/sites-enabled/; then
  cd "$RACINE/frontend" && npm ci --no-audit --no-fund && npm run build
  chown -R "$PROPRIO":"$PROPRIO" dist 2>/dev/null || true
  nginx -t && systemctl reload nginx
  echo "Frontend reconstruit (servi par nginx)."
else
  echo "Frontend publie par Vercel : rien a faire ici (le git push l'a deja mis a jour)."
fi

PORT=$(grep -hoE "proxy_pass https?://(127\.0\.0\.1|localhost):[0-9]+" /etc/nginx/sites-enabled/myaddictive-api 2>/dev/null | grep -oE "[0-9]+$" | head -1 || true)
PORT=${PORT:-8080}
echo "== 3/3 Verification sur le port $PORT (jusqu'a 3 minutes)"
for i in $(seq 1 36); do
  if curl -fsS -o /dev/null "http://localhost:$PORT/api/media/articles?page=0&size=1"; then
    echo "OK : le backend repond."
    journalctl -u myaddictive --since "-5 min" --no-pager | grep -i "legacy" | tail -5 || true
    N=$(ls "$RACINE/medias/actualites" 2>/dev/null | wc -l)
    echo "Images d'articles copiees sur le serveur : $N (si 0 : bash deploy/copier-actualites.sh)"
    exit 0
  fi
  sleep 5
done
echo "[ERREUR] le backend ne repond pas apres 3 minutes. Dernieres lignes du journal :"
journalctl -u myaddictive -n 60 --no-pager
exit 1
