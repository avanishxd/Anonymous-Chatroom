import { useEffect, useState, useCallback } from "react";
import { BrowserRouter as Router, Routes, Route, Navigate } from "react-router-dom";
import { generateDeviceFingerprint } from "./utils/fingerprint";
import { getApiBase } from "./utils/apiBase";
import LandingPage from "./pages/LandingPage";
import InterestPage from "./pages/InterestPage";
import ChatPage from "./pages/ChatPage";
import BlockedPage from "./pages/BlockedPage";

function App() {
  const [deviceHash, setDeviceHash] = useState("");
  const [sessionToken, setSessionToken] = useState("");
  const [selfId, setSelfId] = useState("");  // HMAC'd fingerprint hash — matches msg.sender
  // Restore matchData from sessionStorage on load
  const [matchData, setMatchDataState] = useState(() => {
    try {
      const saved = sessionStorage.getItem('matchData');
      return saved ? JSON.parse(saved) : null;
    } catch {
      return null;
    }
  });
  const [isBlocked, setIsBlocked] = useState(false);
  const [loading, setLoading] = useState(true);

  // Wrapper that saves matchData to sessionStorage whenever it changes
  const setMatchData = useCallback((data) => {
    setMatchDataState(data);
    if (data) {
      sessionStorage.setItem('matchData', JSON.stringify(data));
    } else {
      sessionStorage.removeItem('matchData');
    }
  }, []);

  useEffect(() => {
    async function initDevice() {
      try {
        const hash = await generateDeviceFingerprint();
        setDeviceHash(hash);
        console.log("[IDENTITY] final id used:", hash);

        const apiBase = getApiBase();
        const initUrl = `${apiBase}/api/session/init`;

        // Initialize secure session
        const response = await fetch(initUrl, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json'
          },
          body: JSON.stringify({ fingerprintHash: hash })
        });

        if (response.ok) {
          const data = await response.json();
          setSessionToken(data.sessionToken);
          setSelfId(data.fingerprintHash || "");
          localStorage.setItem('sessionToken', data.sessionToken);
          console.log("[IDENTITY] secure selfId:", data.fingerprintHash);

          const recoveryResponse = await fetch(`${apiBase}/api/match/status?fingerprint=${encodeURIComponent(hash)}`);
          if (recoveryResponse.ok) {
            const recoveryData = await recoveryResponse.json();
            if (recoveryData.status === 'ACTIVE' && recoveryData.roomId) {
              setMatchData({ roomId: recoveryData.roomId, matched: true, selfName: 'You' });
            }
          }
        } else {
          console.error("Failed to initialize session");
          setIsBlocked(true);
        }
      } catch (error) {
        console.error("Error initializing device session:", error);
        setIsBlocked(true);
      } finally {
        setLoading(false);
      }
    }

    initDevice();
  }, [setMatchData]);

  if (loading || !deviceHash || (!sessionToken && !isBlocked)) {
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
                sessionToken={sessionToken}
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
              selfId={selfId}
              sessionToken={sessionToken}
              onLeave={() => setMatchData(null)}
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
