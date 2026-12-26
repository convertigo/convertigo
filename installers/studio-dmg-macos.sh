#!/bin/bash
# Signs a Convertigo Studio for macOS and packages it in a disk image, for build_studio_mac.
#
# usage: studio-dmg-macos.sh <ConvertigoStudio.app> <app name> <bundle identifier> <volume name> <dmg> <identity>
#
# The app is moved into the disk image under <app name>, next to a link to /Applications, and signed
# with <identity>, as is the disk image. The identity "-" signs ad hoc, to try the packaging locally.
# The notarization is left to the caller.
set -euo pipefail

source_app=$1 app_name=$2 bundle_id=$3 volume=$4 dmg=$5 identity=$6
here=$(cd "$(dirname "$0")" && pwd)
stage="$(dirname "$source_app")/dmg"
app="$stage/$app_name"

mkdir "$stage"
mv "$source_app" "$app"
/usr/libexec/PlistBuddy -c "Set :CFBundleIdentifier $bundle_id" "$app/Contents/Info.plist"
# the bundled Node.js runtime needs macOS 13.5, more than Eclipse and Java
/usr/libexec/PlistBuddy -c "Set :LSMinimumSystemVersion 13.5" "$app/Contents/Info.plist"

plugin=$(echo "$app"/Contents/Eclipse/plugins/com.twinsoft.convertigo.studio_*)
test -d "$plugin"
web_inf="$plugin/tomcat/webapps/convertigo/WEB-INF"
# the Node.js runtime is bundled since 8.5
if [ -f "$web_inf/node/bin/node" ]; then
  codesign --entitlements "$here/entitlements.plist" --options=runtime -f --sign "$identity" "$web_inf/node/bin/node"
fi
python3 "$here/sign-jar-natives-macos.py" "$plugin/lib" "$identity"
python3 "$here/sign-pouchdb-macos.py" "$web_inf" "$plugin/lib" "$identity"
codesign --entitlements "$here/entitlements.plist" --options=runtime --deep -vvv -f --sign "$identity" "$app"
codesign --verify --deep --strict "$app"

ln -s /Applications "$stage/Applications"
hdiutil create -volname "$volume" -srcfolder "$stage" -format ULFO -ov "$dmg"
if [ "$identity" = "-" ]; then
  codesign --sign - "$dmg"
else
  codesign --sign "$identity" --timestamp "$dmg"
fi
hdiutil verify "$dmg"
