# Wiresay Practice

A small shop for practicing with Wiresay on Android. No Gradle: `build.sh` calls the Android SDK tools directly.

```bash
android/build.sh            # build/phonescope-practice.apk
android/build.sh --install  # build, install on the phone via adb and launch
```

Its screens are one page, [`app/shop.html`](../app/shop.html), the same as on an iPhone. `MainActivity` is the phone around
the page: every request is an ordinary Android one, so it follows the phone's proxy. The app trusts user certificates and
allows http, so the proxy sees all traffic. Everything it buys and sells comes from its own server,
`practice.wiresay.com` (the [`server/`](../server) folder): a REST API under `/api/v2`, GraphQL and a WebSocket.

| Where in the shop | What it sends | What to check |
| --- | --- | --- |
| The first screen | GET `/api/v2/products`, a banner and its PNG | "Empty response", "Long text", "Lots of data"; a binary response |
| Search | GET `/api/v2/search`, which takes over 3 seconds | The turtle in the list; a spinner in the app |
| A product | GET `/api/v2/products/481` | A product with `"stock": 0` from a stub or a check is marked "Out of stock" |
| A product, again and again | Nothing new: the card's 4 MB photo is never freed | "Memory leak check" says it looks like a leak |
| **Buy in one tap** | POST `/graphql`, `mutation PlaceOrder` | The warning on the request in Wiresay; "Edit and send" |
| The cart | POST `/api/v2/cart`, POST `/api/v2/promo` | The server counts the total: change the answer and see what the app believes |
| **Checkout → Pay** | POST `/api/v2/orders` with a card number, CVV and `api_key` | Masking. With the code `WELCOME` the server answers 500: the text, **Try again** |
| Account → **Sign in** | POST `/api/v2/auth/login` with a password, a token in the response | The password and the token are hidden |
| Account | GET `/api/v2/me` with `Authorization: Bearer` | "Session expired": the login opens, the cart is not lost |
| Account → Recent orders | POST `/graphql`: `GetOrders`, and `GetProfile` when signed in | Errors inside a 200 answer, a partial response |
| Account → **My orders** | GET `https://api.demo-shop.test/v1/orders`, a backend that doesn't exist | Stubs: the screen works before the server does |
| **Track the order** | A WebSocket that stays open, see [Live order](#live-order-a-websocket) | The app connects again after a break, and no update is lost or shown twice |

The login is `tester`, the password `practice-2026`: both are already typed in. The card is a test number.

With no network, on a timeout and on a certificate error, a screen says so in words and offers **Retry**.

## The tester's menu

Account → **Tester's menu** holds what a shop has no button for.

| Row | What it does | What to check |
| --- | --- | --- |
| 10 requests at once | Ten GETs in parallel | The list does not get mixed up |
| A request without encryption | http without TLS, `session_id` in the URL | Visible without a certificate |
| Write an error to the log | A warning and an error in logcat | Logs |
| Crash the app | It closes at once | The crash in the log |
| A long catalogue | 500 rows that are slow to draw | Phone → smoothness: dropped frames while scrolling |
| Slow start | 1.5 s of work before the first frame (restart the app) | Phone → launch time |
| The product card frees its memory | The fix of the leak: switch it on and the check says no leak | "Memory leak check" |

A launch can do what a tap would, which is handy for recording videos, with the same names as the iPhone app's `-action`:
`adb shell am start -n app.phonescope.practice/.MainActivity -e action orders` (`products`, `search`, `slow`, `login`,
`checkout`, `error500`, `http`, `burst`, `log`, `card-leak`, `card`, `orders`, `gql-orders`, `gql-profile`, `gql-buy`,
`live`, `long-list`).

## The server's bug

An order with a promo code breaks the shop's server: POST `/api/v2/orders` answers 500 with `internal_error` as soon as
the body has `"promo"`. The app is not at fault and says only "Something went wrong". Wiresay shows whose error it is;
take the code off in the cart and the same order goes through.

## My orders: a screen without a backend

The orders screen is written, the server isn't: `api.demo-shop.test` never resolves (`.test` is a reserved domain).
On its own the app says the orders server isn't ready yet. Through Wiresay without a stub it says it couldn't load
your orders (502): the proxy answers 502 for a server it cannot find. With a stub, Wiresay answers in the server's place.

In Wiresay: **Stubs → Import** and pick `stubs/orders.json`. It has one stub with seven variants;
switch between them and open **My orders** again:

| Variant | What the screen shows |
| --- | --- |
| Three orders | On the way, delivered, cancelled |
| No orders | The empty state |
| Very long name | A 120-character product name |
| Unknown status | `awaiting_pickup`, a status the app doesn't know |
| 100 orders | A long list |
| Slow server, 4 s | The loading indicator |
| Server error 500 | The error message and **Retry** |

Two bugs are left in on purpose, for a tester to find with these stubs: "1 items" instead of "1 item", and an
unknown status shown as the raw `awaiting_pickup`.

## GraphQL

Three places talk to the app's GraphQL server, `https://practice.wiresay.com/graphql`. Every request is a POST to that
one address: what is asked is in the body. Wiresay reads the operation out of it, so the three requests have their own
names and their own checks and stubs.

| Where | Operation | What to check |
| --- | --- | --- |
| Account → Recent orders | `query GetOrders`: orders and recommendations | "Server is broken", "Partial response", "Empty response", "Lots of data" |
| Account, signed in | `query GetProfile`: the loyalty points | "Session expired": the login opens |
| A product → **Buy in one tap** | `mutation PlaceOrder` with a product, a quantity and the cart's promo code | The warning on the request in Wiresay; "Edit and send" |

A GraphQL server reports a failure inside an answer with code 200, in `errors`. The points read it, as every
screen should. The other two don't, and four bugs are left in on purpose:

- **Recent orders + "Server is broken":** the app says "No orders yet" instead of an error.
- **Recent orders + "Partial response":** the recommendations come back as `null` with an error next to them, and
  the app shows "Unexpected response" instead of the orders that did arrive. The schema allows `null` there.
- **Buy in one tap** sends the quantity as text (`"1"`) where the schema wants a number. The server refuses it, and
  Wiresay marks the request: "Error inside the response".
- **Buy in one tap** says "Order placed" anyway. To prove the server is fine, use **Edit and send**, change
  `"quantity": "1"` to `"quantity": 1` in the variables and send: the order comes back.

`stubs/graphql.json` has stubs for `GetOrders` and `GetProfile`, each with several variants. They are switched off
in the file, so importing them doesn't replace the server until you turn one on.

## Live order: a WebSocket

**Track the order** (Account, or after an order is placed) opens a connection that stays open, `wss://practice.wiresay.com/live` (its code is in
[`server/src/live.js`](../server/src/live.js)). The server sends an update every 3 seconds until the order is
delivered, about a minute, then says goodbye with code 1000. The app sends a `ping` every 10 seconds, and
**Send a note to the courier** sends one message the server confirms. **Follow again** starts over.

In Wiresay the connection is one row, **WebSocket**, with every message under it. Select it, open
**Break it on purpose** and start a check while the order is on its way. This needs Wiresay newer than 0.2.4.

| Check | What Wiresay does | What a good app does |
| --- | --- | --- |
| Server is broken | Closes the connection as the server would, code 1011 | Says the connection is lost and connects again |
| Session expired | Closes it with code 1008; a new connection gets 401 | Opens the login, does not knock again and again |
| No internet | Cuts it without a goodbye; a new one does not open | Says it is offline, connects again when the check is off |
| Server stays silent | Keeps it open and lets nothing from the server through | Notices the silence and says so |
| Slow internet | Delays every message by 3–10 s | Shows messages in order, sends nothing twice |
| Connection drops | Breaks it on a message now and then | Connects again and goes on from where it was |

Five bugs are left in on purpose:

- **Server is broken:** the screen still says "● Live", and no update ever comes. The app got the close with
  code 1011 and did nothing.
- **Server stays silent:** the same "● Live" for as long as you wait. The app sends its pings and never looks
  whether a pong came back.
- **No internet**, then switch the check off: the app connects again, which is right, and then shows the
  earlier updates a second time. It says `"after": 0` in its `hello` instead of the number of the last update
  it has: the message is in Wiresay.
- **Slow internet**, then **Send a note to the courier:** the note goes twice, and "The courier got your note"
  shows twice. The app waits 2 seconds for an answer and sends the note again as a new one.
- **Session expired:** the app tries to connect every 2 seconds for ever instead of asking to log in. Each
  try is a new row with 401 in Wiresay.

`-e action live` opens the screen at launch.

## Analytics

Every action sends a Mixpanel event to `api.mixpanel.com/track` with a made-up project token, so Mixpanel
drops them, but Wiresay's **Analytics** tab reads them. Load the tracking plan
`analytics/tracking-plan.csv` there.

| Action | Event |
| --- | --- |
| Start | `app_open`, `screen_view` |
| The goods load | `product_list_viewed` |
| A search | `Search` |
| Sign in | `login` |
| **Add to cart** | `add_to_cart` |
| An order goes through | `purchse` |
| My orders | `orders_viewed` |
| A deep link | `deeplink_opened` |

Bugs left in on purpose, and what Wiresay shows for them:

- `Search` instead of `search`: marked as a likely typo.
- `add_to_cart` without `price` and `currency`: missing parameters.
- `purchse` instead of `purchase`: an event that isn't in the plan, and `purchase` never seen.
- `screen_view` fires twice on start: counted twice.
- `deeplink_opened` isn't in the plan; `share_product` is in the plan but the app has no such button.

## The Phone tab

- **Dark mode:** the screen follows it, but the names of the goods on the first screen stay dark and disappear on the
  dark background.
- **Large font:** in the cart the room for a row is fixed, so the buttons that change the quantity are cut off.
- **App language:** Russian, Spanish and German; "My orders" is left in English in Russian, and the long
  German words are cut off on the two buttons of a product. Arabic and Hebrew mirror the layout (`supportsRtl`).
- **Deep links:** `wiresay-practice://orders` opens the orders, `wiresay-practice://product/481` a product. A product that
  does not exist (`product/0`) says so; a link without a number (`product/abc`) does nothing and says nothing, which is
  a bug; any other link says "Unknown link". The former `phonescope-practice://` links work too.
- **Permissions:** on Android 13+ the app asks to send notifications on first start; resetting permissions asks
  again. With the permission, an order "On the way" in **My orders** shows a notification.
