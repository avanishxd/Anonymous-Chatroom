import { useEffect, useState } from "react";
import { BrowserRouter as Router, Routes, Route, Navigate } from "react-router-dom";
import { generateDeviceFingerprint } from "./utils/fingerprint";
import LandingPage from "./pages/LandingPage";
import InterestPage from "./pages/InterestPage";
import ChatPage from "./pages/ChatPage";
import BlockedPage from "./pages/BlockedPage";

const API_URL = process.env.REACT_APP_API_URL || 'http://localhost:8080';

function App() {
  const [deviceHash, setDeviceHash] = useState("");
  const [matchData, setMatchData] = useState(null);
  const [isBlocked, setIsBlocked] = useState(false);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    async function initDevice() {
      try {
        const hash = await generateDeviceFingerprint();
        setDeviceHash(hash);
        console.log("Device Hash:", hash);

        // Check if this fingerprint is already active
        const response = await fetch(`${API_URL}/api/status/${hash}`);
        if (response.ok) {
          const data = await response.json();
          if (data.active) {
            console.warn("Session already active for this device.");
            setIsBlocked(true);
          }
        }
      } catch (error) {
        console.error("Error initializing device session:", error);
      } finally {
        setLoading(false);
      }
    }

    initDevice();
  }, []);

  if (loading || !deviceHash) {
    return (
      <div style={{
        display: 'flex',
        flexDirection: 'column',
        justifyContent: 'center',
        alignItems: 'center',
        height: '100vh',
        background: '#050505',
        color: '#fff',
        fontFamily: 'Inter, sans-serif'
      }}>
        <div className="loader"></div>
        <p style={{ marginTop: '20px', color: '#a1a1aa' }}>Initializing secure session...</p>
      </div>
    );
  }

  return (
    <Router>
      <Routes>
        <Route
          path="/"
          element={isBlocked ? <Navigate to="/blocked" /> : <LandingPage />}
        />
        <Route
          path="/interests"
          element={
            isBlocked ? <Navigate to="/blocked" /> : (
              <InterestPage
                fingerprint={deviceHash}
                onMatch={setMatchData}
              />
            )
          }
        />
        <Route
          path="/chat"
          element={
            <ChatPage
              matchData={matchData}
              fingerprint={deviceHash}
            />
          }
        />
        <Route path="/blocked" element={<BlockedPage />} />
        <Route path="*" element={<Navigate to="/" />} />
      </Routes>
    </Router>
  );
}

export default App;

