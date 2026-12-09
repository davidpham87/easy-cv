/*! Cross-origin isolation service worker for static hosts (e.g. GitHub Pages)
 *  that cannot set custom COOP/COEP HTTP headers. Enables SharedArrayBuffer
 *  and SQLite WASM OPFS persistence while remaining a no-op when the host
 *  already provides cross-origin isolation.
 */
if (typeof window === "undefined") {
  self.addEventListener("install", () => self.skipWaiting());

  self.addEventListener("activate", (event) => {
    event.waitUntil(self.clients.claim());
  });

  self.addEventListener("fetch", (event) => {
    const req = event.request;
    let reqUrl;
    try {
      reqUrl = new URL(req.url);
    } catch {
      return;
    }
    if (reqUrl.origin !== self.location.origin) {
      return;
    }
    if (req.cache === "only-if-cached" && req.mode !== "same-origin") {
      return;
    }

    event.respondWith(
      fetch(req)
        .then((response) => {
          if (response.status === 0) {
            return response;
          }

          const reqOrigin = new URL(req.url, self.location.href).origin;
          const isSameOrigin = reqOrigin === self.location.origin;
          const headers = new Headers(response.headers);
          headers.set("Cross-Origin-Embedder-Policy", "require-corp");
          headers.set("Cross-Origin-Opener-Policy", "same-origin");
          headers.set(
            "Cross-Origin-Resource-Policy",
            isSameOrigin ? "same-origin" : "cross-origin"
          );

          return new Response(response.body, {
            status: response.status,
            statusText: response.statusText,
            headers,
          });
        })
        .catch((err) => {
          console.error("[coi-serviceworker] fetch failed:", err);
          throw err;
        })
    );
  });
} else {
  (() => {
    const reloadedKey = "easy-cv:coi-reloaded";

    if (window.crossOriginIsolated) {
      window.sessionStorage.removeItem(reloadedKey);
      return;
    }
    if (!window.isSecureContext || !("serviceWorker" in navigator)) {
      return;
    }

    const swUrl = new URL("coi-serviceworker.js", document.baseURI).href;

    const reloadOnce = () => {
      if (!window.sessionStorage.getItem(reloadedKey)) {
        window.sessionStorage.setItem(reloadedKey, "1");
        window.location.reload();
      }
    };

    navigator.serviceWorker.addEventListener("controllerchange", reloadOnce);

    navigator.serviceWorker
      .register(swUrl)
      .then((registration) => {
        if (registration.active) {
          reloadOnce();
        }
      })
      .catch((err) => {
        console.warn("[coi-serviceworker] registration failed:", err);
      });
  })();
}
