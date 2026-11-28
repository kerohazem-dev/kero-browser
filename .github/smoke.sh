mkdir -p /tmp/smoke /tmp/t/a /tmp/t/b/myext-main
adb install -r app/build/outputs/apk/debug/app-debug.apk
# test files: A unsigned MV2 xpi with id; B MV3 zip, no id, inside a folder
cat > /tmp/t/a/manifest.json <<'J'
{"manifest_version":2,"name":"TestA","version":"1.0","browser_specific_settings":{"gecko":{"id":"testa@kero"}},"content_scripts":[{"matches":["https://example.com/*"],"js":["c.js"]}]}
J
echo "document.title='A_OK'" > /tmp/t/a/c.js
(cd /tmp/t/a && zip -q ../a.xpi manifest.json c.js)
cat > /tmp/t/b/myext-main/manifest.json <<'J'
{"manifest_version":3,"name":"TestB","version":"1.0","background":{"service_worker":"bg.js"},"content_scripts":[{"matches":["https://example.com/*"],"js":["c.js"]}]}
J
echo "console.log('b')" > /tmp/t/b/myext-main/bg.js; echo "document.title='B_OK'" > /tmp/t/b/myext-main/c.js
(cd /tmp/t/b && zip -qr ../b.zip myext-main)
curl -sL -o /tmp/t/dr.xpi "https://addons.mozilla.org/firefox/downloads/latest/darkreader/latest.xpi"
ls -la /tmp/t
for f in a.xpi b.zip dr.xpi; do adb push /tmp/t/$f /data/local/tmp/$f; adb shell chmod 644 /data/local/tmp/$f; done
for f in a.xpi b.zip dr.xpi; do
  adb shell am force-stop com.kerohazem.kerobrowser; sleep 2; adb logcat -c
  adb shell run-as com.kerohazem.kerobrowser cp /data/local/tmp/$f /data/data/com.kerohazem.kerobrowser/cache/$f
  adb shell am start -n com.kerohazem.kerobrowser/.MainActivity --es exttest /data/data/com.kerohazem.kerobrowser/cache/$f
  sleep 50
  adb exec-out screencap -p > /tmp/smoke/ext_$f.png
  adb logcat -d | grep -E "KeroBrowser:" | cut -c1-500 > /tmp/smoke/log_$f.txt
done
exit 0
