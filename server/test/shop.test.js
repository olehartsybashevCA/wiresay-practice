import assert from "node:assert/strict";
import { test } from "node:test";
import worker from "../src/index.js";
import { LOGIN, PASSWORD, shop } from "../src/shop.js";

const at = (path, init) => new Request(`https://practice.wiresay.com${path}`, init);
const ask = async (path, body, headers = {}) => {
  const r = await worker.fetch(at(path, body === undefined ? { headers } : { method: "POST", headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(body) }), {});
  return [r.status, r.headers.get("Content-Type").startsWith("application/json") ? await r.json() : new Uint8Array(await r.arrayBuffer())];
};
const CARD = { card: "4242 4242 4242 4242", cvv: "123" };

test("the goods come in the language asked for, one of them sold out", async () => {
  const [status, body] = await ask("/api/v2/products?lang=ru");
  assert.equal(status, 200);
  assert.deepEqual(body.products.map((p) => p.id), [481, 512, 530, 547, 563, 570]);
  assert.equal(body.products[0].title, "Настольная лампа");
  assert.equal(body.products.find((p) => p.id === 547).stock, 0);
  assert.equal((await ask("/api/v2/products?lang=xx"))[1].products[0].title, "Table lamp");
  const [, one] = await ask("/api/v2/products/481?lang=es");
  assert.deepEqual([one.title, one.price, typeof one.description], ["Lámpara de mesa", 89.9, "string"]);
  assert.deepEqual((await ask("/api/v2/products/0"))[0], 404);
});

test("the search finds a name in any language, and takes its time", async () => {
  const waited = [];
  const r = await shop(at("/api/v2/search?q=Lamp&lang=en"), new URL("https://practice.wiresay.com/api/v2/search?q=Lamp&lang=en"), async (ms) => void waited.push(ms));
  const body = await r.json();
  assert.ok(waited[0] > 3000, "slower than the 3 seconds Wiresay calls slow");
  assert.deepEqual([body.found, body.products.map((p) => p.id)], [1, [481]]);
  const none = await shop(at("/api/v2/search?q="), new URL("https://practice.wiresay.com/api/v2/search?q="), async () => {});
  assert.equal((await none.json()).found, 0);
});

test("a session: the login gives a token, the profile wants it", async () => {
  assert.equal((await ask("/api/v2/auth/login", { login: LOGIN, password: "wrong" }))[0], 401);
  const [status, session] = await ask("/api/v2/auth/login", { login: LOGIN, password: PASSWORD });
  assert.equal(status, 200);
  assert.match(session.token, /^eyJ[\w-]+\.eyJ[\w-]+\.[\w-]+$/, "it looks like a JWT, so Wiresay hides it");
  assert.equal((await ask("/api/v2/me"))[0], 401);
  assert.equal((await ask("/api/v2/me", undefined, { Authorization: "Bearer nonsense" }))[0], 401);
  const [ok, me] = await ask("/api/v2/me", undefined, { Authorization: `Bearer ${session.token}` });
  assert.deepEqual([ok, me.name], [200, "Test User"]);
});

test("the cart is counted on the server, with and without the code", async () => {
  const items = [{ product_id: 481, quantity: 1 }, { product_id: 512, quantity: 2 }];
  const [, plain] = await ask("/api/v2/cart", { items });
  assert.deepEqual([plain.subtotal, plain.total, plain.items[1].title], [118.9, 118.9, "Stone mug"]);
  const [, cheaper] = await ask("/api/v2/cart?lang=ru", { items, promo: "WELCOME" });
  assert.deepEqual([cheaper.discount, cheaper.total, cheaper.items[0].title], [10, 107.01, "Настольная лампа"]);
  assert.equal((await ask("/api/v2/promo", { code: "WELCOME" }))[1].discount, 10);
  assert.equal((await ask("/api/v2/promo", { code: "OLD" }))[0], 422);
  for (const bad of [{ items: [{ product_id: 1, quantity: 1 }] }, { items: [{ product_id: 481, quantity: 0 }] }, { items: "all" }, {}]) assert.equal((await ask("/api/v2/cart", bad))[0], 400);
});

test("an order goes through, is declined without a card, and breaks the server with a promo code", async () => {
  const items = [{ product_id: 481, quantity: 1 }];
  const [status, order] = await ask("/api/v2/orders", { items, payment: CARD, api_key: "pk_test_practice" });
  assert.deepEqual([status, order.order_id, order.total], [201, 1042, 89.9]);
  assert.equal((await ask("/api/v2/orders", { items, payment: { card: "12" } }))[0], 402);
  assert.equal((await ask("/api/v2/orders", { items: [], payment: CARD }))[0], 400);
  const [broken, why] = await ask("/api/v2/orders", { items, promo: "WELCOME", payment: CARD });
  assert.deepEqual([broken, why.error], [500, "internal_error"]);
});

test("a banner with a real picture, and nothing behind other addresses", async () => {
  const [, list] = await ask("/api/v2/banners");
  const [status, png] = await ask(list.banners[0].image);
  assert.equal(status, 200);
  assert.deepEqual([...png.slice(0, 8)], [137, 80, 78, 71, 13, 10, 26, 10]);
  assert.equal((await ask("/api/v2/nothing"))[0], 404);
  assert.equal((await ask("/api/v2/products", {}))[0], 404, "a POST to the list of goods");
});

test("the shop's goods can be bought over GraphQL by their number, the old ones as before", async () => {
  const place = "mutation PlaceOrder($input: PlaceOrderInput!) { placeOrder(input: $input) { order { total items } } }";
  const [, own] = await ask("/graphql", { query: place, variables: { input: { productId: "481", quantity: 2 } } });
  assert.deepEqual(own.data.placeOrder.order, { total: 179.8, items: 2 });
  const [, old] = await ask("/graphql", { query: place, variables: { input: { productId: "p-2", quantity: 1 } } });
  assert.equal(old.data.placeOrder.order.total, 9.99);
});

test("bugs for the access checks: an order without a sign-in, anybody's order, a password's hash, the server's own lines", async () => {
  const get = async (path, headers = {}) => shop(new Request(`https://x${path}`, { headers }), new URL(`https://x${path}`));
  const mine = await (await get("/api/v2/orders/1042")).json();
  assert.equal(mine.customer.id, 2047);
  const next = await get("/api/v2/orders/1043");
  assert.equal(next.status, 200);
  assert.notEqual((await next.json()).customer.id, 2047);
  assert.equal((await get("/api/v2/orders/42")).status, 404);
  const login = await shop(new Request("https://x/api/v2/auth/login", { method: "POST", body: JSON.stringify({ login: "tester", password: "practice-2026" }) }), new URL("https://x/api/v2/auth/login"));
  const { token } = await login.json();
  assert.match((await (await get("/api/v2/me", { Authorization: `Bearer ${token}` })).json()).password_hash, /^\$2b\$/);
  const order = { items: [{ product_id: 481, quantity: 1 }], promo: "WELCOME", payment: { card: "4111 1111 1111 1111" } };
  const broken = await shop(new Request("https://x/api/v2/orders", { method: "POST", body: JSON.stringify(order) }), new URL("https://x/api/v2/orders"));
  assert.equal(broken.status, 500);
  assert.match((await broken.json()).stack, /node_modules\/shop-core\/lib\/promo\.js:41:27/);
});

test("receipts are given for a token in the address, the bug of the app that Wiresay marks", async () => {
  const get = (path) => shop(new Request(`https://x${path}`), new URL(`https://x${path}`));
  assert.equal((await get("/api/v2/receipts")).status, 401);
  assert.equal((await (await get("/api/v2/receipts?access_token=abc")).json()).receipts[0].order_id, 1042);
});
