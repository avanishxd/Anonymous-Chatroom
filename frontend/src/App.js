import { useEffect, useState } from "react";
import { generateDeviceFingerprint } from "./utils/fingerprint";

function App() {
  const [deviceHash, setDeviceHash] = useState("");

  useEffect(() => {
    async function initFingerprint() {
      const hash = await generateDeviceFingerprint();
      setDeviceHash(hash);
      console.log("Device Hash:", hash);
    }

    initFingerprint();
  }, []);

  return (
    <div style={{ padding: "40px" }}>
      <h2>Anonymous Chat System</h2>
      <p>Device Hash:</p>
      <code style={{ wordBreak: "break-all" }}>{deviceHash}</code>
    </div>
  );
}

export default App;
