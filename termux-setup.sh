#!/data/data/com.termux/files/usr/bin/sh
# First push of this folder: makes the GitHub repo, sets the signing secrets, pushes, waits for CI and grabs the APK.
# The signing key lives in ~/.mhr-port-tool (release.jks, password, alias). Keep it: updates need the same key.
# Later updates are plain git commit + push; CI builds and replaces the release of the VERSION file's version.
set -e
REPO_NAME=mhr-port-tool
HERE=$(cd "$(dirname "$0")" && pwd)
KEYDIR="$HOME/.mhr-port-tool"

command -v gh >/dev/null && command -v git >/dev/null || pkg install -y gh git
gh auth setup-git
OWNER=$(gh api user -q .login)
REPO="$OWNER/$REPO_NAME"

if [ ! -f "$KEYDIR/release.jks" ]; then
    command -v keytool >/dev/null || pkg install -y openjdk-17
    mkdir -p "$KEYDIR"
    head -c 18 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' > "$KEYDIR/password"
    echo mhrport > "$KEYDIR/alias"
    keytool -genkeypair -keystore "$KEYDIR/release.jks" -alias mhrport -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$(cat "$KEYDIR/password")" -keypass "$(cat "$KEYDIR/password")" -dname "CN=$OWNER" >/dev/null 2>&1
    echo "created $KEYDIR/release.jks - back it up"
fi
PW=$(cat "$KEYDIR/password")
ALIAS=$(cat "$KEYDIR/alias" 2>/dev/null || echo mhrport)

gh repo view "$REPO" >/dev/null 2>&1 || gh repo create "$REPO" --private -d "MH Rise PC mods to Switch .pak, on Android"
base64 -w0 "$KEYDIR/release.jks" | gh secret set KEYSTORE_BASE64 -R "$REPO"
gh secret set KEYSTORE_PASSWORD -R "$REPO" -b "$PW"
gh secret set KEY_PASSWORD -R "$REPO" -b "$PW"
gh secret set KEY_ALIAS -R "$REPO" -b "$ALIAS"

cd "$HERE"
if [ ! -d .git ]; then
    git init -q -b main
    git add -A
    git -c user.name="$OWNER" -c user.email="$OWNER@users.noreply.github.com" commit -qm "MHR Port Tool $(cat VERSION)"
    git remote add origin "https://github.com/$REPO.git"
fi
BEFORE=$(gh run list -R "$REPO" -L 1 --json databaseId -q '.[0].databaseId' 2>/dev/null || true)
git push -q -u origin main

echo "waiting for CI..."
RUN=
for i in $(seq 1 30); do
    RUN=$(gh run list -R "$REPO" -L 1 --json databaseId -q '.[0].databaseId' 2>/dev/null || true)
    [ -n "$RUN" ] && [ "$RUN" != "$BEFORE" ] && break
    RUN=; sleep 4
done
if [ -z "$RUN" ]; then
    gh workflow run build.yml -R "$REPO" --ref main; sleep 8
    RUN=$(gh run list -R "$REPO" -L 1 --json databaseId -q '.[0].databaseId')
fi
echo "https://github.com/$REPO/actions/runs/$RUN"
# gh run watch hangs sometimes on termux, just poll
while :; do
    ST=$(gh run view "$RUN" -R "$REPO" --json status,conclusion -q '.status + " " + .conclusion' 2>/dev/null || echo "?")
    case "$ST" in
        "completed success") echo "build ok"; break ;;
        completed*) echo "build failed ($ST)"; gh run view "$RUN" -R "$REPO" --log-failed | tail -40; exit 1 ;;
    esac
    printf '.'; sleep 15
done

OUT=/sdcard/Download/mhr-port-tool
[ -d /sdcard/Download ] || { termux-setup-storage; sleep 4; }
rm -rf "$OUT" && mkdir -p "$OUT"
gh run download "$RUN" -R "$REPO" -n mhr-port-tool-apk -D "$OUT"
APK=$(ls "$OUT"/*.apk | head -n 1)
echo
echo "APK: $APK"
command -v termux-open >/dev/null && termux-open "$APK" || true
