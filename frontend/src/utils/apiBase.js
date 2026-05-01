/**
 * API origin for HTTP + SockJS.
 * - Prefer REACT_APP_API_URL when set at build time (e.g. local CRA -> http://localhost:8080).
 * - Otherwise use the current page origin so Docker/nginx can proxy /api and /ws on port 80.
 */
export function getApiBase() {
  const fromEnv = process.env.REACT_APP_API_URL;
  if (fromEnv != null && String(fromEnv).trim() !== "") {
    return String(fromEnv).replace(/\/$/, "");
  }
  if (typeof window !== "undefined" && window.location && window.location.origin) {
    const { hostname, port, origin } = window.location;
    // Default CRA dev server: API on 8080 unless REACT_APP_API_URL is set above
    if (hostname === "localhost" && port === "3000") {
      return "http://localhost:8080";
    }
    return origin;
  }
  return "http://localhost:8080";
}

/**
 * WebSocket origin for native WebSocket connections.
 * Converts http:// to ws:// and https:// to wss://.
 */
export function getWsBase() {
  const httpBase = getApiBase();
  if (httpBase.startsWith("https://")) {
    return httpBase.replace("https://", "wss://");
  }
  return httpBase.replace("http://", "ws://");
}
