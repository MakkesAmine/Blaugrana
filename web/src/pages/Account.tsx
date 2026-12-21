import { useEffect, useState, type FormEvent } from "react";
import { api, ApiError } from "../api/client";
import { useAuth } from "../auth/AuthContext";
import { Link, useNavigate } from "../router";

const tooMany = (e: ApiError) => (e.status === 429 ? `Too many attempts. Try again in ${e.retryAfter ?? 60} seconds.` : "Something went wrong. Please try again.");

export function Account() {
  const { user, ready } = useAuth();
  const navigate = useNavigate();
  const [password, setPassword] = useState("");
  const [sure, setSure] = useState(false);
  const [error, setError] = useState("");
  useEffect(() => {
    if (ready && !user) navigate("/login?next=/account");
  }, [ready, user, navigate]);
  if (!user) return <p role="status">Checking your session…</p>;

  async function close(e: FormEvent) {
    e.preventDefault();
    setError("");
    try {
      await api.delete("/api/me", { password });
      api.forget();
      navigate("/");
    } catch (err) {
      const x = err as ApiError;
      setError(x.status === 403 ? "That password is wrong." : tooMany(x));
    }
  }

  return (
    <div className="panel narrow">
      <h1>My account</h1>
      <p>Signed in as <strong>{user.email}</strong>.</p>
      <p><Link to="/tickets">My tickets and order history</Link></p>
      <form onSubmit={close} className="form danger" aria-labelledby="close-title">
        <h2 id="close-title">Close my account</h2>
        <p className="hint">Upcoming orders are cancelled and refunded, then your personal data is erased. This cannot be undone.</p>
        {error && <p role="alert" className="notice">{error}</p>}
        <label>
          Password
          <input type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
        </label>
        <label className="check">
          <input type="checkbox" checked={sure} onChange={(e) => setSure(e.target.checked)} /> I understand
        </label>
        <button type="submit" disabled={!sure}>Close my account</button>
      </form>
    </div>
  );
}

export function Forgot() {
  const [email, setEmail] = useState("");
  const [sent, setSent] = useState(false);
  const [error, setError] = useState("");
  const [link, setLink] = useState("");

  async function submit(e: FormEvent) {
    e.preventDefault();
    setError("");
    try {
      await api.post("/api/auth/forgot", { email }).catch((x: ApiError) => {
        if (x.status !== 202) throw x;
      });
    } catch (err) {
      const x = err as ApiError;
      if (x.status >= 400) return setError(tooMany(x));
    }
    setSent(true);
    // on a development machine the test mailbox shows the message; elsewhere this address does not exist
    const mails = await api.get<{ body: string }[]>(`/api/dev/mail?email=${encodeURIComponent(email)}`).catch(() => []);
    const found = mails[0]?.body;
    if (found?.startsWith("/reset?token=")) setLink(found);
  }

  return (
    <form onSubmit={submit} className="panel narrow form" aria-labelledby="forgot-title">
      <h1 id="forgot-title">Forgot your password?</h1>
      {error && <p role="alert" className="notice">{error}</p>}
      {sent ? (
        <>
          <p role="status">If an account exists for {email}, a link to choose a new password has been sent. It works once, for 30 minutes.</p>
          {link && <p className="hint">Test mailbox of this demo: <Link to={link}>open the message</Link></p>}
        </>
      ) : (
        <>
          <label>
            E-mail
            <input type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
          </label>
          <button type="submit" className="primary">Send the link</button>
        </>
      )}
      <p><Link to="/login">Back to log in</Link></p>
    </form>
  );
}

export function Reset() {
  const token = new URLSearchParams(window.location.search).get("token") ?? "";
  const [password, setPassword] = useState("");
  const [done, setDone] = useState(false);
  const [error, setError] = useState("");

  async function submit(e: FormEvent) {
    e.preventDefault();
    setError("");
    try {
      await api.post("/api/auth/reset", { token, password });
      setDone(true);
    } catch (err) {
      const x = err as ApiError;
      setError(x.code === "BAD_RESET_TOKEN" ? "This link was already used or has expired. Ask for a new one." : tooMany(x));
    }
  }

  return (
    <form onSubmit={submit} className="panel narrow form" aria-labelledby="reset-title">
      <h1 id="reset-title">Choose a new password</h1>
      {error && <p role="alert" className="notice">{error}</p>}
      {done ? (
        <p role="status">Password changed. All your sessions were closed. <Link to="/login">Log in</Link></p>
      ) : (
        <>
          <label>
            New password
            <input type="password" autoComplete="new-password" required minLength={10} value={password} onChange={(e) => setPassword(e.target.value)} />
          </label>
          <button type="submit" className="primary">Change password</button>
        </>
      )}
    </form>
  );
}
