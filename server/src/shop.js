// The shop of the Wiresay Practice apps, as a REST API under /api/v2. It keeps nothing: the cart travels in the request,
// an order is answered but not saved, and every visitor signs in as the same customer.
//   GET  /api/v2/banners, /api/v2/banners/7.png
//   GET  /api/v2/products?lang=ru, /api/v2/products/481?lang=ru, /api/v2/search?q=lamp   (the search is slow on purpose)
//   POST /api/v2/auth/login {"login", "password"}      GET /api/v2/me with Authorization: Bearer …
//   POST /api/v2/cart {"items": [{"product_id", "quantity"}], "promo"}      POST /api/v2/promo {"code"}
//   POST /api/v2/orders {"items", "promo", "payment": {"card", "cvv"}, "api_key"}
// One bug is left in on purpose, on the server's side: an order with a promo code answers 500.

export const LOGIN = "tester", PASSWORD = "practice-2026";
const SEARCH_TAKES = 3200; // milliseconds: more than the 3 seconds Wiresay calls slow

const NAMES = {
  en: { 481: "Table lamp", 512: "Stone mug", 530: "Tall vase", 547: "Oak stool", 563: "Pendant light", 570: "Round mirror" },
  ru: { 481: "Настольная лампа", 512: "Кружка из камня", 530: "Высокая ваза", 547: "Дубовый табурет", 563: "Подвесная лампа", 570: "Круглое зеркало" },
  es: { 481: "Lámpara de mesa", 512: "Taza de gres", 530: "Jarrón alto", 547: "Taburete de roble", 563: "Lámpara colgante", 570: "Espejo redondo" },
  de: { 481: "Tischleuchte", 512: "Steinzeugbecher", 530: "Hohe Bodenvase", 547: "Eichenholzhocker", 563: "Pendelleuchte", 570: "Rundspiegel" },
};
const ABOUT = {
  en: "Matt steel, warm light, a cotton cord. Made to stand on a table for years.",
  ru: "Матовая сталь, тёплый свет, хлопковый провод. Чтобы стояла на столе годами.",
  es: "Acero mate, luz cálida, cable de algodón. Hecha para durar años sobre la mesa.",
  de: "Mattierter Stahl, warmes Licht, Baumwollkabel. Gemacht, um jahrelang auf dem Tisch zu stehen.",
};
export const CATALOG = [
  { id: 481, price: 89.9, stock: 12, rating: 4.7 },
  { id: 512, price: 14.5, stock: 40, rating: 4.8 },
  { id: 530, price: 42.0, stock: 7, rating: 4.5 },
  { id: 547, price: 129.0, stock: 0, rating: 4.6 },
  { id: 563, price: 75.0, stock: 3, rating: 4.4 },
  { id: 570, price: 64.0, stock: 9, rating: 4.3 },
];
// The bug left in on purpose says too much as well: lines of the server's own code
const BROKEN = {
  error: "internal_error", message: "Could not create the order", trace_id: "8f14e45f-ceea-4e67-a0b1-2c5d9f3a7b10",
  stack: "TypeError: Cannot read properties of undefined (reading 'discount')\n    at applyPromo (/srv/shop/node_modules/shop-core/lib/promo.js:41:27)\n    at placeOrder (/srv/shop/src/orders.js:88:17)",
};

const json = (data, status = 200) =>
  new Response(JSON.stringify(data, null, 2), { status, headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" } });
const refuse = (status, error, message) => json({ error, message }, status);
const round = (v) => Math.round(v * 100) / 100;
const langOf = (url) => (NAMES[url.searchParams.get("lang")] ? url.searchParams.get("lang") : "en");
const product = (p, lang) => ({ id: p.id, title: NAMES[lang][p.id], price: p.price, currency: "EUR", stock: p.stock, rating: p.rating });

const b64 = (text) => btoa(text).replace(/=+$/, "").replace(/\+/g, "-").replace(/\//g, "_");
/** Looks like a session token and is none: nothing is signed, and the server takes any token that looks like this one */
const token = () => `${b64('{"alg":"HS256","typ":"JWT"}')}.${b64(JSON.stringify({ sub: "2047", name: "Test User", exp: Math.floor(Date.now() / 1000) + 3600 }))}.cHJhY3RpY2Utbm90LWEtcmVhbC1zaWduYXR1cmU`;
const signedIn = (request) => /^Bearer [\w-]+\.[\w-]+\.[\w-]+$/.test(request.headers.get("Authorization") || "");

/** A one-colour PNG, 320×120, in the shop's sand: a binary answer that is a real picture */
const PNG = Uint8Array.from(atob("iVBORw0KGgoAAAANSUhEUgAAAUAAAAB4CAIAAAAMrLyJAAABGUlEQVR42u3TQQkAAAgEwesf0Aj+bWAIX8LAJFjYTBfwVCQAAwMGBgwMBgYMDBgYMDAYGDAwYGAwMGBgwMCAgcHAgIEBAwMGBgMDBgYMDAYGDAwYGDAwGBgwMGBgwMBgYMDAgIHBwICBAQMDBgYDAwYGDAwGVgEMDBgYMDAYGDAwYGDAwGBgwMCAgcHAgIEBAwMGBgMDBgYMDBgYDAwYGDAwGBgwMGBgwMBgYMDAgIEBA4OBAQMDBgYDAwYGDAwYGAwMGBgwMBgYMDBgYMDAYGDAwICBAQODgQEDAwYGAwMGBgwMGBgMDBgYMDBgYDAwYGDAwGBgwMCAgQEDg4EBAwMGBgwMBgYMDBgYDAwYGDAwYGAwMGBg4GoBzTV1gIT+oYUAAAAASUVORK5CYII="), (c) => c.charCodeAt(0));

async function body(request) {
  try {
    const text = await request.text();
    const data = text.length <= 100_000 && text ? JSON.parse(text) : null;
    return data !== null && typeof data === "object" && !Array.isArray(data) ? data : null;
  } catch {
    return null;
  }
}

/** What the items cost, and null when one of them is no product of the shop or is asked for in no sensible number */
function priced(items, promo, lang) {
  if (!Array.isArray(items) || items.length > 50) return null;
  const lines = [];
  for (const it of items) {
    const p = CATALOG.find((x) => x.id === Number(it?.product_id)), n = it?.quantity;
    if (!p || !Number.isInteger(n) || n < 1 || n > 99) return null;
    lines.push({ product_id: p.id, title: NAMES[lang][p.id], quantity: n, price: p.price });
  }
  const sum = round(lines.reduce((s, l) => s + l.price * l.quantity, 0));
  return { items: lines, subtotal: sum, discount: promo === "WELCOME" ? 10 : 0, total: promo === "WELCOME" ? round(sum * 0.9) : sum, currency: "EUR" };
}

/** An answer of the shop, or undefined when the address is not the shop's. `wait` is how the search takes its time: a test passes its own */
export async function shop(request, url, wait = (ms) => new Promise((ok) => setTimeout(ok, ms))) {
  if (!url.pathname.startsWith("/api/v2/")) return undefined;
  const path = url.pathname.slice("/api/v2".length), lang = langOf(url), method = request.method;
  const at = (m, p) => method === m && path === p;

  if (at("GET", "/banners")) return json({ banners: [{ id: 7, title: "Free delivery this week", image: "/api/v2/banners/7.png" }] });
  if (at("GET", "/banners/7.png")) return new Response(PNG, { headers: { "Content-Type": "image/png", "Cache-Control": "no-store" } });
  if (at("GET", "/products")) return json({ products: CATALOG.map((p) => product(p, lang)), page: 1, pages: 1 });
  if (at("GET", "/search")) {
    const q = (url.searchParams.get("q") || "").trim().toLowerCase();
    await wait(SEARCH_TAKES);
    const found = q ? CATALOG.filter((p) => Object.values(NAMES).some((names) => names[p.id].toLowerCase().includes(q))) : [];
    return json({ query: q, found: found.length, products: found.map((p) => product(p, lang)) });
  }
  const one = method === "GET" && /^\/products\/(\d{1,9})$/.exec(path);
  if (one) {
    const p = CATALOG.find((x) => x.id === Number(one[1]));
    return p ? json({ ...product(p, lang), description: ABOUT[lang], colors: ["ochre", "graphite"] }) : refuse(404, "not_found", `No product with id ${one[1]}`);
  }
  if (at("POST", "/auth/login")) {
    const d = await body(request);
    if (d?.login !== LOGIN || d?.password !== PASSWORD) return refuse(401, "wrong_credentials", "Wrong login or password");
    return json({ token: token(), token_type: "Bearer", expires_in: 3600, user_id: 2047 });
  }
  if (at("GET", "/me")) {
    if (!signedIn(request)) return refuse(401, "unauthorized", "The session has expired");
    // Left in on purpose: the app has no use for the hash of its user's password
    return json({ id: 2047, name: "Test User", email: "test@example.com", orders: 3, password_hash: "$2b$12$Kix0vQeWnUu0yT7pB1mZ9eVQ3r8sJd5fGhLkPqXc2aN6oWt4RyZuS" });
  }
  // Two bugs left in on purpose: an order is given without a sign-in, and anybody's order by its number
  const order = method === "GET" && /^\/orders\/(\d{1,9})$/.exec(path);
  if (order) {
    const n = Number(order[1]);
    if (n < 1000 || n > 1099) return refuse(404, "not_found", `No order with number ${n}`);
    const mine = n === 1042;
    return json({ order_id: n, status: "delivered", total: mine ? 107.01 : round(40 + ((n * 37) % 160) + 0.5), currency: "EUR",
      customer: mine ? { id: 2047, name: "Test User", email: "test@example.com" } : { id: 2000 + (n % 50), name: "Anna Keller", email: "anna.keller@example.com" } });
  }
  if (at("GET", "/receipts")) {
    // The token comes in the address: a bug of the app, left in on purpose. The server takes it as it is
    return url.searchParams.get("access_token") ? json({ receipts: [{ order_id: 1042, total: 107.01, currency: "EUR" }] }) : refuse(401, "unauthorized", "The session has expired");
  }
  if (at("POST", "/promo")) {
    const d = await body(request);
    return d?.code === "WELCOME" ? json({ code: "WELCOME", discount: 10 }) : refuse(422, "promo_unknown", "No such promo code");
  }
  if (at("POST", "/cart")) {
    const d = await body(request), cart = priced(d?.items, d?.promo, lang);
    return cart ? json(cart) : refuse(400, "bad_cart", "The cart needs items with a product_id of the shop and a quantity from 1 to 99");
  }
  if (at("POST", "/orders")) {
    const d = await body(request), cart = priced(d?.items, d?.promo, lang);
    if (!cart || !cart.items.length) return refuse(400, "bad_order", "An order needs items with a product_id of the shop and a quantity from 1 to 99");
    if (!d.payment || typeof d.payment.card !== "string" || d.payment.card.replace(/\D/g, "").length < 12) return refuse(402, "card_declined", "The card was declined");
    // The bug left in on purpose
    if (d.promo) return json(BROKEN, 500);
    return json({ order_id: 1042, status: "created", total: cart.total, currency: "EUR", delivery: "tomorrow" }, 201);
  }
  return refuse(404, "not_found", "No such address in the shop");
}
