# Wiresay Practice for iPhone

A small shop for practicing with Wiresay on an iPhone: the twin of [`android/`](../android). Its screens are the same
page, [`app/shop.html`](../app/shop.html), in a web view; `Phone` (ShopView.swift) is the iPhone around it. SwiftUI,
iOS 17+, no dependencies. Everything it buys and sells comes from the app's own server, `practice.wiresay.com`.

```bash
ios/build.sh                          # build, install and launch on the booted simulator
TEAM=<team id> ios/build.sh --device  # the same on the iPhone on the cable
ios/build.sh -- -action orders        # launch and do what a tap would
```

For the iPhone, Xcode must know your Apple account (Xcode → Settings → Accounts) so it can sign the app with
automatic signing. Or open `PhonescopePractice.xcodeproj`, pick your team under Signing & Capabilities and press Run.
On the iPhone, Developer Mode must be on.

The page sends no request itself: the app sends them with URLSession, so Wiresay sees them through the Wi-Fi proxy once
the certificate is trusted. Plain HTTP is allowed on purpose (App Transport Security is off). The log is written with
`Logger` (subsystem `app.phonescope.practice`) and shows up in the Logs tab for the process **WiresayPractice**.

What each screen sends, what to check and every bug left in on purpose are in
[`android/README.md`](../android/README.md): the shop, its tester's menu, My orders without a backend, GraphQL, the
live order, analytics, deep links and the order notification are the same. The stubs file and the tracking plan are
shared: `stubs/orders.json`, `stubs/graphql.json` and `analytics/tracking-plan.csv`.

What differs on an iPhone:

- The tester's menu has **Where am I**: the phone's location on a map, with the address and the speed, to check a place
  or a route set on Wiresay's Location tab. It has no long catalogue and no slow start.
- **Track the order** and **Where am I** are native screens that open over the shop.
- The page's letters follow the phone's text size because the app tells the page how large they are.
- Wiresay switches the app's language on an iPhone; dark mode, font size, deep links and notifications work in the
  simulator.

`-action` takes `products`, `search`, `slow`, `login`, `checkout`, `error500`, `http`, `burst`, `log`, `card-leak`,
`card`, `orders`, `gql-orders`, `gql-profile`, `gql-buy`, `live` or `location`: handy for recording videos.
