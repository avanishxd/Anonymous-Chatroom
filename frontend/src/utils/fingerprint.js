/**
 * Simple SHA-256 hash function that works in non-secure contexts
 * Used as fallback when crypto.subtle is not available (HTTP, not HTTPS)
 */
async function sha256(message) {
  // Check if crypto.subtle is available (only on HTTPS or localhost)
  if (window.crypto && window.crypto.subtle) {
    const encoder = new TextEncoder();
    const data = encoder.encode(message);
    const hashBuffer = await crypto.subtle.digest("SHA-256", data);
    const hashArray = Array.from(new Uint8Array(hashBuffer));
    return hashArray.map((b) => b.toString(16).padStart(2, "0")).join("");
  }

  // Fallback: Simple hash for development (non-secure contexts)
  // This is a basic hash - NOT cryptographically secure, but works for dev testing
  let hash = 0;
  for (let i = 0; i < message.length; i++) {
    const char = message.charCodeAt(i);
    hash = ((hash << 5) - hash) + char;
    hash = hash & hash; // Convert to 32bit integer
  }

  // Make it look like a hex hash and add the original string hash for uniqueness
  // Create a longer hash by combining multiple operations
  let extendedHash = "";
  for (let i = 0; i < 8; i++) {
    let subHash = 0;
    for (let j = 0; j < message.length; j++) {
      const char = message.charCodeAt(j);
      subHash = ((subHash << 5) - subHash + i) + char;
      subHash = subHash & subHash;
    }
    extendedHash += Math.abs(subHash).toString(16).padStart(8, "0");
  }

  return extendedHash;
}

function createFallbackDeviceId() {
  if (window.crypto && typeof window.crypto.randomUUID === "function") {
    return window.crypto.randomUUID();
  }
  return "device-" + Date.now() + "-" + Math.random().toString(36).substr(2, 12);
}

function getOrCreateDeviceId() {
  try {
    const saved = localStorage.getItem("deviceId");
    const deviceId = saved || createFallbackDeviceId();
    if (!saved) {
      localStorage.setItem("deviceId", deviceId);
    }
    return deviceId;
  } catch (error) {
    console.warn("Persistent device ID unavailable, using session fallback:", error);
    return createFallbackDeviceId();
  }
}

// Generate device fingerprint and hash it
export async function generateDeviceFingerprint() {
  const fallbackDeviceId = getOrCreateDeviceId();

  try {
    // Load FingerprintJS only when available. Privacy tools may block this path.
    const FingerprintJS = await import("@fingerprintjs/fingerprintjs");
    const fingerprintLoader = FingerprintJS.default || FingerprintJS;
    const fp = await fingerprintLoader.load();

    // Get fingerprint data
    const result = await fp.get();

    // This is the stable fingerprint identifier
    const visitorId = result.visitorId || fallbackDeviceId;

    // Hash it using SHA-256 (with fallback for non-HTTPS)
    const hashHex = await sha256(visitorId);
    console.log("[IDENTITY] final id used:", hashHex);

    return hashHex;
  } catch (error) {
    console.warn("Fingerprint unavailable, using device ID fallback:", error);
    console.log("[IDENTITY] Using fallback deviceId:", fallbackDeviceId);
    console.log("[IDENTITY] final id used:", fallbackDeviceId);
    return fallbackDeviceId;
  }
}
