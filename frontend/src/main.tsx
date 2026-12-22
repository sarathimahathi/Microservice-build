import { createRoot } from "react-dom/client";
import { LogOut, UserRound } from "lucide-react";
import { login, logout, me } from "./api";
import "./style.css";

function App() {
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
        <div className="tools">Signed in with Keycloak</div>
        <div className="thread">
          <div className="bubble">
            <b>Account</b>
            <p>{me.name}</p>
            {me.email && <p>{me.email}</p>}
          </div>
          <div className="bubble">
            <b>My Keycloak ID</b>
            <code data-testid="subject">{me.uid}</code>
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
