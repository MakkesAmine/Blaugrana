import { createContext, useContext, useEffect, useState, type AnchorHTMLAttributes, type ReactNode } from "react";

/** A very small router: the pages are few and the addresses simple. */
export interface Route {
  name: "matches" | "match" | "login" | "register" | "tickets" | "account" | "forgot" | "reset" | "gate" | "admin" | "rewards" | "season-pass" | "notfound";
  params: Record<string, string>;
}

export function matchRoute(path: string): Route {
  const clean = path.split("?")[0]!.replace(/\/+$/, "") || "/";
  if (clean === "/") return { name: "matches", params: {} };
  if (clean === "/login") return { name: "login", params: {} };
  if (clean === "/register") return { name: "register", params: {} };
  for (const name of ["tickets", "account", "forgot", "reset", "gate", "admin", "rewards", "season-pass"] as const) {
    if (clean === `/${name}`) return { name, params: {} };
  }
  const m = /^\/matches\/(\d+)$/.exec(clean);
  if (m) return { name: "match", params: { id: m[1]! } };
  return { name: "notfound", params: {} };
}

const RouterContext = createContext<{ path: string; navigate: (to: string) => void }>({ path: "/", navigate: () => {} });

export function Router({ children }: { children: ReactNode }) {
  const [path, setPath] = useState(() => window.location.pathname + window.location.search);
  useEffect(() => {
    const onPop = () => setPath(window.location.pathname + window.location.search);
    window.addEventListener("popstate", onPop);
    return () => window.removeEventListener("popstate", onPop);
  }, []);
  const navigate = (to: string) => {
    window.history.pushState({}, "", to);
    setPath(to);
    window.scrollTo(0, 0);
    document.getElementById("main")?.focus(); // keyboard users land on the new page, not on the old link
  };
  return <RouterContext.Provider value={{ path, navigate }}>{children}</RouterContext.Provider>;
}

export function useRoute(): Route & { path: string } {
  const { path } = useContext(RouterContext);
  return { ...matchRoute(path), path };
}

export function useNavigate() {
  return useContext(RouterContext).navigate;
}

export function Link({ to, onClick, ...rest }: { to: string } & AnchorHTMLAttributes<HTMLAnchorElement>) {
  const navigate = useNavigate();
  return (
    <a
      href={to}
      {...rest}
      onClick={(e) => {
        onClick?.(e);
        if (e.defaultPrevented || e.metaKey || e.ctrlKey || e.shiftKey || e.button !== 0) return;
        e.preventDefault();
        navigate(to);
      }}
    />
  );
}
