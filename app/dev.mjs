// The shop's page in a browser, without a phone: node app/dev.mjs [port], then http://localhost:8787/?lang=ru&action=orders
// The page asks this server for what a phone would do. Requests to practice.wiresay.com are answered by the server's own
// code (server/src), so nothing leaves this computer; the orders' host does not exist here either.
import { createServer } from "node:http";
import { readFileSync } from "node:fs";
import worker from "../server/src/index.js";

const page = new URL("shop.html", import.meta.url);
const said = [];
/** What the page asked the phone for, for a test to look at */
export const heard = () => said;

async function send(id, method, url, headers, body, binary) {
  const began = Date.now();
  const done = (status, text) => `answered(${id}, ${status}, ${JSON.stringify(text)}, ${Date.now() - began})`;
  if (url.startsWith("https://practice.wiresay.com")) {
    const r = await worker.fetch(new Request(url, { method, headers: JSON.parse(headers), body: body || undefined }), {});
    return done(r.status, binary ? Buffer.from(await r.arrayBuffer()).toString("base64") : await r.text());
  }
  if (url.startsWith("http://httpbin.org")) return done(200, JSON.stringify({ args: Object.fromEntries(new URL(url).searchParams), url }, null, 2));
  return done(0, "host");
}

export function serve(port = 0) {
  const server = createServer(async (req, res) => {
    const url = new URL(req.url, "http://localhost");
    if (url.pathname === "/") return res.writeHead(200, { "content-type": "text/html; charset=utf-8" }).end(readFileSync(page));
    if (url.pathname !== "/__phone") return res.writeHead(404).end();
    let text = "";
    for await (const part of req) text += part;
    const { name, args } = JSON.parse(text);
    const asked = new URL(req.headers.referer ?? "http://localhost/").searchParams;
    said.push([name, ...args]);
    let js = "";
    if (name === "ready") {
      js = `boot(${JSON.stringify({ lang: asked.get("lang") ?? "en", rtl: asked.has("rtl"), version: "dev", slowStart: false, cardFixed: asked.has("fixed"), fontScale: 1, action: asked.get("action"), link: asked.get("link") })})`;
    } else if (name === "send") js = await send(...args);
    res.writeHead(200, { "content-type": "text/javascript; charset=utf-8" }).end(js);
  });
  return new Promise((ok) => server.listen(port, "127.0.0.1", () => ok(server)));
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const server = await serve(Number(process.argv[2] ?? 8787));
  console.log(`http://localhost:${server.address().port}/`);
}
