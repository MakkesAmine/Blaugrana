import { api } from "./api/client";
import { Emblem } from "./brand/Emblem";
import { Photo } from "./brand/Photo";
import { AuthProvider, useAuth } from "./auth/AuthContext";
import { AuthForm } from "./pages/Login";
import { Matches } from "./pages/Matches";
import { MatchPage } from "./pages/MatchPage";
import { Tickets } from "./pages/Tickets";
import { Link, Router, useRoute } from "./router";

function Header() {
  const { user, ready } = useAuth();
  const { name } = useRoute();
  const current = (route: string) => (name === route ? ("page" as const) : undefined);
  return (
    <header className="top">
      <a className="skip" href="#main">Skip to content</a>
      <Link to="/" className="brand"><Emblem /><b>Blaugrana</b></Link>
      <nav aria-label="Main">
        {ready && !user && (
          <>
            <Link to="/login" className="nav-btn" aria-current={current("login")}>Log in</Link>
            <Link to="/register" className="nav-btn gold" aria-current={current("register")}>Join the culers</Link>
          </>
        )}
        {ready && user && (
          <>
            <Link to="/" className="nav-btn" aria-current={current("matches")}>Matches</Link>
            <Link to="/tickets" className="nav-btn" aria-current={current("tickets")}>My tickets</Link>
            <span className="culer">
              <i aria-hidden="true">{user.email.charAt(0).toUpperCase()}</i>
              <span><b>Hola, culer</b><small>{user.email}</small></span>
            </span>
            <button className="logout" onClick={() => api.logout()}>Log out</button>
          </>
        )}
      </nav>
    </header>
  );
}

/** A faint photograph behind the inner pages. */
function Backdrop() {
  const { name } = useRoute();
  const file = name === "match" ? "inside-screens.webp" : name === "tickets" ? "web/messi-2009.jpg" : name === "matches" ? null : "outside-night.webp";
  return file ? <Photo key={file} name={file} className="backdrop" /> : null;
}

function Page() {
  const route = useRoute();
  switch (route.name) {
    case "matches": return <Matches />;
    case "match": return <MatchPage id={Number(route.params.id)} key={route.params.id} />;
    case "login": return <AuthForm mode="login" />;
    case "register": return <AuthForm mode="register" />;
    case "tickets": return <Tickets />;
    default: return <><h1>Page not found</h1><p><Link to="/">Back to the matches</Link></p></>;
  }
}

export function App() {
  return (
    <Router>
      <AuthProvider>
        <Header />
        <Backdrop />
        <main id="main" tabIndex={-1}>
          <Page />
        </main>
        <footer>
          Unofficial personal project, not affiliated with any football club. Matches, opponents, prices and users are synthetic; prices are
          estimates. Payment is simulated.
        </footer>
      </AuthProvider>
    </Router>
  );
}
