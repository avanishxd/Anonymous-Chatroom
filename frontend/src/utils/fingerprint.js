import FingerprintJS from "@fingerprintjs/fingerprintjs";

// Generate device fingerprint and hash it
export async function generateDeviceFingerprint() {
  // Load FingerprintJS
  const fp = await FingerprintJS.load();

  // Get fingerprint data
  const result = await fp.get();

  // This is the stable fingerprint identifier
  const visitorId = result.visitorId;

  // Hash it using SHA-256
  const encoder = new TextEncoder();
  const data = encoder.encode(visitorId);
  const hashBuffer = await crypto.subtle.digest("SHA-256", data);

  // Convert hash to hex string
  const hashArray = Array.from(new Uint8Array(hashBuffer));
  const hashHex = hashArray
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");

   return hashHex;
  //return visitorId;
}
