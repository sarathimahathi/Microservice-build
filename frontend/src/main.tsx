import { useState } from "react";
import { createRoot } from "react-dom/client";
import { LogOut, UserRound } from "lucide-react";
import { login, logout, me } from "./api";
import { LocationTools } from "./Tools";
import "maplibre-gl/dist/maplibre-gl.css";
import "./style.css";

function App() {
  const [peer, select] = useState(me.uid);
  const [input, setInput] = useState("");
  return (
    <div className="app focused">
      <nav>
        <UserRound />
        <span className="self">{me.name[0].toUpperCase()}</span>
      </nav>
      <aside>
        <header>
          <h1>CircleUp</h1>
        </header>
        <div className="row active">
          <UserRound />
          <strong>{me.name}</strong>
        </div>
      </aside>
      <article>
        <header>
          <strong className="title">CircleUp · {me.name}</strong>
          <button onClick={logout}>
            <LogOut />
            Sign out
          </button>
        </header>
        <LocationTools key={peer} peer={peer} />
        <div className="thread">
          <div className="bubble">
            <b>My Keycloak ID</b>
            <code data-testid="subject">{me.uid}</code>
          </div>
          <div className="bubble">
            <b>Live location</b>
            {peer === me.uid
              ? "Private view. Only you can see your point."
              : "Sharing target: " + peer}
            <p>
              Exchange IDs with someone you trust. Both people enter the other
              person's ID to view the same map. Choose a duration on Live map to
              start sharing your own location.
            </p>
            <form
              onSubmit={(event) => {
                event.preventDefault();
                select(input.trim().toLowerCase());
              }}
            >
              <input
                aria-label="Contact ID"
                placeholder="Contact ID"
                required
                pattern="[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"
                value={input}
                onChange={(e) => setInput(e.target.value)}
              />
              <button className="primary">Select contact</button>
            </form>
            {peer !== me.uid && (
              <button
                onClick={() => {
                  select(me.uid);
                  setInput("");
                }}
              >
                Return to private view
              </button>
            )}
          </div>
        </div>
      </article>
    </div>
  );
}

const root = createRoot(document.getElementById("root")!);
login()
  .then(() => root.render(<App />))
  .catch(() =>
    root.render(<main>Sign-in failed. Check Keycloak and reload.</main>),
  );
