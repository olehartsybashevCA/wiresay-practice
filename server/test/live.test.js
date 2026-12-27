import assert from "node:assert/strict";
import { test } from "node:test";
import worker from "../src/index.js";
import { live, update, UPDATES } from "../src/live.js";

// What the server's end of a WebSocket looks like to live(): an EventTarget with send and close
function socket() {
  const s = new EventTarget();
  s.sent = [];
  s.closed = null;
  s.send = (text) => s.sent.push(JSON.parse(text));
  s.close = (code, reason) => {
    s.closed = [code, reason];
    s.dispatchEvent(new Event("close"));
  };
  s.hear = (message) => {
    const e = new Event("message");
    e.data = typeof message === "string" ? message : JSON.stringify(message);
    s.dispatchEvent(e);
  };
  return s;
}

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

test("an order is followed to the door, then the server says goodbye", async () => {
  const s = socket();
  live(s, 2);
  s.hear({ type: "hello", order: "1042", after: 0 });
  await wait(120);
  assert.deepEqual(s.sent[0], { type: "welcome", order: "1042", updates: UPDATES });
  const updates = s.sent.slice(1);
  assert.deepEqual(updates.map((u) => u.n), Array.from({ length: UPDATES }, (_, i) => i + 1));
  assert.deepEqual(updates.at(-1), { type: "update", n: UPDATES, status: "DELIVERED", text: "Delivered. Enjoy!", eta: 0 });
  assert.equal(updates[0].text, "Order confirmed");
  assert.deepEqual(s.closed, [1000, "Delivered"]);
});

test("an app that comes back gets only what it has not seen", async () => {
  const s = socket();
  live(s, 2);
  s.hear({ type: "hello", order: "1042", after: 17 });
  await wait(40);
  assert.deepEqual(s.sent.slice(1).map((u) => u.n), [18, 19, 20]);
  const all = socket();
  live(all, 1000);
  all.hear({ type: "hello", order: "1042", after: 0 });
  assert.equal(all.sent[1].n, 1);
  all.close(1001, "");
});

test("ping, notes and what the server does not understand", () => {
  const s = socket();
  live(s, 1000);
  s.hear({ type: "ping" });
  s.hear({ type: "note", id: "a1", text: "Leave it at the door" });
  s.hear({ type: "note", text: " " });
  s.hear("not json");
  s.hear({ type: "dance" });
  s.hear({ type: "hello", order: "7" });
  assert.deepEqual(s.sent, [
    { type: "pong" },
    { type: "note_saved", id: "a1", text: "Leave it at the door" },
    { type: "error", message: "A note needs a text, 200 characters at most" },
    { type: "error", message: "A message must be JSON" },
    { type: "error", message: "Unknown type: dance" },
    { type: "error", message: "No order with id 7" },
  ]);
  s.close(1001, "");
});

test("nothing is sent after the app has left", async () => {
  const s = socket();
  live(s, 2);
  s.hear({ type: "hello", order: "1042" });
  s.close(1001, "");
  const sent = s.sent.length;
  await wait(20);
  assert.equal(s.sent.length, sent);
});

test("the address answers a plain request with what it is", async () => {
  const r = await worker.fetch(new Request("https://practice.wiresay.com/live"), {});
  assert.equal(r.status, 426);
  assert.match(await r.text(), /WebSocket/);
  assert.equal(update(1).eta, UPDATES - 1);
});
