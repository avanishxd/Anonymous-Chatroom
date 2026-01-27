import { useEffect, useState } from "react";
import { BrowserRouter as Router, Routes, Route, Navigate } from "react-router-dom";
import { generateDeviceFingerprint } from "./utils/fingerprint";
import InterestPage from "./pages/InterestPage";
import ChatPage from "./pages/ChatPage";

function App() {
  const [deviceHash, setDeviceHash] = useState("");
  const [matchData, setMatchData] = useState(null);

  useEffect(() => {
    async function initFingerprint() {
      const hash = await generateDeviceFingerprint();
      setDeviceHash(hash);
      console.log("Device Hash:", hash);
    }

    initFingerprint();
  }, []);

  if (!deviceHash) {
    return (
      <div style={{
        display: 'flex',
        justifyContent: 'center',
        alignItems: 'center',
        height: '100vh',
        background: '#0a0a0a',
        color: '#fff'
      }}>
        Loading...
      </div>
    );
  }

  return (
    <Router>
      <Routes>
        <Route
          path="/"
          element={
            <InterestPage
              fingerprint={deviceHash}
              onMatch={setMatchData}
            />
          }
        />
        <Route
          path="/chat"
          element={
            <ChatPage matchData={matchData} />
          }
        />
        <Route path="*" element={<Navigate to="/" />} />
      </Routes>
    </Router>
  );
}

export default App;

