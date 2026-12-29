#!/bin/bash
# Makes the iPhone build that is checked as a file: build/WiresayPractice-for-checks.ipa.
# It is not for installing: nobody's phone takes it. Drag it into Wiresay's build check, or open it as the archive it is.
# It carries every bug left in on purpose, the two that TestFlight would not take as well: a line that asks for the
# contacts, and the Documents folder opened to Files and a cable. It is signed here, by nobody, with the right to be
# debugged: a build from TestFlight never has that right.
set -euo pipefail
cd "$(dirname "$0")"
out=build/file
rm -rf "$out" && mkdir -p "$out/Payload"
xcodebuild -project PhonescopePractice.xcodeproj -scheme PhonescopePractice -configuration Release -sdk iphoneos \
  -derivedDataPath build CODE_SIGNING_ALLOWED=NO build -quiet
cp -R build/Build/Products/Release-iphoneos/WiresayPractice.app "$out/Payload/"
app="$out/Payload/WiresayPractice.app"
plist="$app/Info.plist"
/usr/libexec/PlistBuddy -c "Add :NSContactsUsageDescription string 'The shop does not use your contacts. This line is a bug left in on purpose.'" \
  -c "Add :UIFileSharingEnabled bool true" -c "Add :LSSupportsOpeningDocumentsInPlace bool true" "$plist"
cat > "$out/rights.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>application-identifier</key>
	<string>PRACTICE.app.phonescope.practice</string>
	<key>get-task-allow</key>
	<true/>
</dict>
</plist>
PLIST
codesign --force --sign - --entitlements "$out/rights.plist" "$app"
(cd "$out" && zip -qry ../WiresayPractice-for-checks.ipa Payload)
ls -l build/WiresayPractice-for-checks.ipa
