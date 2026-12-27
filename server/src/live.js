// An order followed live, over a WebSocket at /live. Every message is JSON with a "type".
//
//   app    {"type": "hello", "order": "1042", "after": 0}   "after": the number of the last update the app has
//   server {"type": "welcome", "order": "1042", "updates": 20}
//   server {"type": "update", "n": 1, "status": "NEW", "text": "Order confirmed", "eta": 19}   one every 3 seconds
//   ...
//   server {"type": "update", "n": 20, "status": "DELIVERED", "text": "Delivered. Enjoy!", "eta": 0}
//          and the server closes the connection with code 1000
//
//   app    {"type": "ping"}                                   server {"type": "pong"}
//   app    {"type": "note", "id": "a1", "text": "Leave it at the door"}
//   server {"type": "note_saved", "id": "a1", "text": "Leave it at the door"}
//
// It keeps nothing: update number n is the same for everyone, so an app that comes back and says
// "after": 7 gets 8 and on, and one that says "after": 0 gets everything again.

export const UPDATES = 20;
export const EVERY_MS = 3000;
const HELLO_MS = 30_000;
const MAX_MESSAGE = 2000;
const MAX_NOTE = 200;
const ORDER = "1042";

export function update(n) {
  if (n >= UPDATES) return { type: "update", n: UPDATES, status: "DELIVERED", text: "Delivered. Enjoy!", eta: 0 };
  const text = n === 1 ? "Order confirmed" : n === 2 ? "Packed" : n === 3 ? "The courier has picked it up"
    : n === UPDATES - 1 ? "The courier is at your door" : "The courier is on the way";
  return { type: "update", n, status: n < 3 ? "NEW" : "ON_THE_WAY", text, eta: UPDATES - n };
}

export function live(socket, every = EVERY_MS) {
  let n = 0;
  let timer = null;
  const say = (message) => socket.send(JSON.stringify(message));
  const problem = (message) => say({ type: "error", message });
  const stop = () => {
    clearInterval(timer);
    clearTimeout(quiet);
    timer = null;
  };
  // A connection that never says what it wants is not kept
  const quiet = setTimeout(() => socket.close(1000, "No hello"), HELLO_MS);
  const next = () => {
    n += 1;
    say(update(n));
    if (n >= UPDATES) {
      stop();
      socket.close(1000, "Delivered");
    }
  };

  socket.addEventListener("message", (event) => {
    if (typeof event.data !== "string" || event.data.length > MAX_MESSAGE) return problem("A message must be JSON text, 2000 characters at most");
    let m;
    try {
      m = JSON.parse(event.data);
    } catch {
      return problem("A message must be JSON");
    }
    if (m === null || typeof m !== "object") return problem('A message needs a "type"');
    if (m.type === "ping") return say({ type: "pong" });
    if (m.type === "hello") {
      if (String(m.order) !== ORDER) return problem(`No order with id ${String(m.order).slice(0, 40)}`);
      const after = Number.isInteger(m.after) ? Math.min(Math.max(m.after, 0), UPDATES) : 0;
      stop();
      n = after;
      say({ type: "welcome", order: ORDER, updates: UPDATES });
      if (n >= UPDATES) return socket.close(1000, "Delivered");
      next();
      timer = setInterval(next, every);
      return;
    }
    if (m.type === "note") {
      if (typeof m.text !== "string" || !m.text.trim() || m.text.length > MAX_NOTE) return problem("A note needs a text, 200 characters at most");
      return say({ type: "note_saved", id: typeof m.id === "string" ? m.id.slice(0, 64) : null, text: m.text });
    }
    return problem(`Unknown type: ${String(m.type).slice(0, 40)}`);
  });
  socket.addEventListener("close", stop);
  socket.addEventListener("error", stop);
}
