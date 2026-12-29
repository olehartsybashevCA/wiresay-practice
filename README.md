# Wiresay Practice

A small shop to practice mobile testing with [Wiresay](https://wiresay.com): it sends real requests, and it has
bugs left in on purpose for you to find. The same shop for Android and iPhone.

**Install it:** [Android APK](https://wiresay.com/get/practice-android) ·
[iPhone via TestFlight](https://testflight.apple.com/join/UtzxdZ1h) · tasks with hints and answers:
[wiresay.com/learn/practice-app](https://wiresay.com/learn/practice-app)

| Folder | Contents |
| --- | --- |
| [`android/`](android) | The Android app: `android/build.sh --install` builds it and installs it on the phone or emulator |
| [`ios/`](ios) | The iPhone app: `ios/build.sh` for the simulator, `TEAM=<team id> ios/build.sh --device` for an iPhone |
| [`app/`](app) | The shop's screens, one page for both apps. `node app/dev.mjs` opens it in a browser, without a phone |
| [`stubs/`](stubs) | Stubs to import into Wiresay (**Stubs → Import**): answers for a server that doesn't exist yet, and for GraphQL operations |
| [`server/`](server) | The app's own server, a Cloudflare Worker at `practice.wiresay.com`: the shop as a REST API under `/api/v2`, GraphQL at `/graphql` and a WebSocket at `/live`. `npm install && npm test` |
| [`analytics/`](analytics) | The tracking plan to load on Wiresay's **Analytics** tab |

What each screen sends and what to check is in [`android/README.md`](android/README.md); the iPhone app is the
same shop ([`ios/README.md`](ios/README.md)).

The app talks to its own small server: a REST API, GraphQL and a WebSocket. One request of the tester's menu goes to the public test service httpbin.org. Analytics events go to Mixpanel with a
made-up project token, so Mixpanel drops them; Wiresay reads them on the way.

Some of the bugs to find: an order that breaks the server when it carries a promo code; analytics events with a typo,
a missing parameter and a duplicate; names that disappear in dark mode; buttons cut off by a large font; a label left
untranslated; an order status the app doesn't know; GraphQL errors the app never reads; a live connection that breaks and the app never notices. The READMEs list all of them, so read them after you have looked.

For Wiresay's build check and access checks (Android, from 2.1): the build can be debugged, keeps its token as plain
text in `shared_prefs/auth.xml` and writes it to the log, opens the long list to other apps, asks for the contacts it
never reads and carries a key of another service in `assets/config.json` (the example from Amazon's documentation: it
opens nothing). The password is typed behind a screen that cannot be photographed; the card's number is not. The
server gives an order without a sign-in and anybody's order by its number, sends the hash of a password with the
profile, shows lines of its own code when an order with a promo code breaks, and takes a token in an address. The
profile sends the user's address to analytics, and the plain `http://` check sends a key along.

The iPhone app has the same ones where an iPhone has such a thing (from 2.1): the token as plain text in the app's
settings and in `Documents/session.json`, which Files and a cable can read; the token in the log; the same key in the
app's bundle; a line that asks for the contacts; the same pinned server. What an iPhone has no match for: a build
from TestFlight cannot be debugged, and a screenshot cannot be forbidden, so the password's screen is covered in the
list of open apps instead. Wiresay's build check reads Android builds only: on an iPhone these are for a look by hand.

**Do not install 2.1 beside real data.** It is a practice build with these holes left open on purpose.

MIT license: use it in your courses and materials freely, see [`LICENSE`](LICENSE).
