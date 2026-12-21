import { useState, type FormEvent } from "react";
import { api, ApiError } from "../api/client";
import { Emblem } from "../brand/Emblem";
import { Photo } from "../brand/Photo";
import { Link, useNavigate } from "../router";

function nextPath(): string {
  const next = new URLSearchParams(window.location.search).get("next");
  return next && next.startsWith("/") && !next.startsWith("//") ? next : "/";
}

export function AuthForm({ mode }: { mode: "login" | "register" }) {
  const navigate = useNavigate();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const register = mode === "register";

  async function submit(e: FormEvent) {
    e.preventDefault();
    setError("");
    setBusy(true);
    try {
      await (register ? api.register(email, password) : api.login(email, password));
      navigate(nextPath());
    } catch (err) {
      const e2 = err as ApiError;
      setError(
        e2.status === 429 ? `Too many attempts. Try again in ${e2.retryAfter ?? 60} seconds.`
        : e2.code === "EMAIL_TAKEN" ? "An account with this e-mail already exists."
        : e2.code === "INVALID_CREDENTIALS_FORMAT" ? "Enter a valid e-mail and a password of at least 10 characters."
        : e2.status === 401 ? "E-mail or password is wrong."
        : "Something went wrong. Please try again.",
      );
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth">
    <div className="auth-side" aria-hidden="true">
      <Photo name={register ? "web/messi-2012-c.jpg" : "web/messi-2012-b.jpg"} />
      <Emblem size={132} />
      <p>{register ? "Become a culer. Every ticket in your pocket." : "Your seats are waiting, culer."}</p>
    </div>
    <form onSubmit={submit} className="form" aria-labelledby="form-title">
      <h1 id="form-title">{register ? "Create an account" : "Log in"}</h1>
      {error && <p role="alert" className="notice">{error}</p>}
      <label>
        E-mail
        <input type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
      </label>
      <label>
        Password
        <input type="password" autoComplete={register ? "new-password" : "current-password"} required minLength={register ? 10 : undefined}
          value={password} onChange={(e) => setPassword(e.target.value)} aria-describedby={register ? "pw-hint" : undefined} />
      </label>
      {register && <p id="pw-hint" className="hint">At least 10 characters. Use a password you do not use anywhere else.</p>}
      <button type="submit" className="primary" disabled={busy}>{busy ? "Please wait…" : register ? "Create account" : "Log in"}</button>
      {!register && <p><Link to="/forgot">Forgot your password?</Link></p>}
      <p>
        {register ? <>Already have an account? <Link to={`/login${window.location.search}`}>Log in</Link></> : <>New here? <Link to={`/register${window.location.search}`}>Create an account</Link></>}
      </p>
    </form>
    </div>
  );
}
