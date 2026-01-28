import React from 'react';
import { useNavigate } from 'react-router-dom';
import { Shield, Home, MessageSquare } from 'lucide-react';
import './BlockedPage.css';

const BlockedPage = () => {
    const navigate = useNavigate();

    return (
        <div className="blocked-container">
            <div className="blocked-card">
                <div className="shield-icon-wrapper">
                    <Shield className="shield-icon" size={64} />
                    <div className="shield-glow"></div>
                </div>

                <h1 className="blocked-title">Only One Session per Device</h1>
                <p className="blocked-subtitle">
                    You already have an active session on this device.
                </p>

                <div className="blocked-info-box">
                    <p>
                        To maintain privacy and prevent abuse, only one anonymous chat session
                        is allowed per device at a time. Please end your current session
                        before starting a new one.
                    </p>
                </div>

                <button
                    className="go-home-button"
                    onClick={() => navigate('/')}
                >
                    <Home size={20} />
                    <span>Go Home</span>
                </button>

                <p className="blocked-footer">
                    If you're experiencing issues, try closing all browser tabs and windows,
                    then return to the site.
                </p>
            </div>
        </div>
    );
};

export default BlockedPage;
