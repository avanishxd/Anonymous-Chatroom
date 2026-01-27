import React from 'react';
import { useNavigate } from 'react-router-dom';
import './LandingPage.css';

const LandingPage = () => {
  const navigate = useNavigate();

  const handleStartChat = () => {
    navigate('/interests');
  };

  return (
    <div className="landing-page">
      {/* Header Section */}
      <div className="landing-header">
        <div className="landing-icon">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
            <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
          </svg>
        </div>
        <h1 className="landing-title">Anonymous Interest-Based Chat</h1>
        <p className="landing-subtitle">
          Chat 1-on-1 with people who share your interests — no login, no tracking.
        </p>
      </div>

      {/* Top Feature Cards */}
      <div className="feature-cards-top">
        <div className="feature-card-small">
          <div className="icon">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
              <circle cx="12" cy="7" r="4" />
            </svg>
          </div>
          <h3>No Login Required</h3>
        </div>

        <div className="feature-card-small">
          <div className="icon">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <circle cx="12" cy="12" r="10" />
              <polyline points="12 6 12 12 16 14" />
            </svg>
          </div>
          <h3>Ephemeral Chats</h3>
        </div>

        <div className="feature-card-small">
          <div className="icon">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <rect x="5" y="2" width="14" height="20" rx="2" ry="2" />
              <line x1="12" y1="18" x2="12.01" y2="18" />
            </svg>
          </div>
          <h3>One Session per Device</h3>
        </div>

        <div className="feature-card-small">
          <div className="icon">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
              <circle cx="12" cy="12" r="3" />
            </svg>
          </div>
          <h3>Privacy-First</h3>
        </div>
      </div>

      {/* Bottom Feature Cards */}
      <div className="feature-cards-bottom">
        <div className="feature-card-large">
          <div className="icon">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2" />
              <circle cx="9" cy="7" r="4" />
              <path d="M23 21v-2a4 4 0 0 0-3-3.87" />
              <path d="M16 3.13a4 4 0 0 1 0 7.75" />
            </svg>
          </div>
          <h3>Choose an Interest</h3>
          <p>Select from a variety of topics that interest you. No personal information needed.</p>
        </div>

        <div className="feature-card-large">
          <div className="icon">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2" />
            </svg>
          </div>
          <h3>Get Matched Instantly</h3>
          <p>We'll connect you with someone who shares the same interest. Fast and anonymous.</p>
        </div>

        <div className="feature-card-large">
          <div className="icon">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
            </svg>
          </div>
          <h3>Chat Privately — Then It Disappears</h3>
          <p>Have a meaningful conversation. When you're done, the chat is permanently deleted.</p>
        </div>
      </div>

      {/* CTA Button */}
      <button className="cta-button" onClick={handleStartChat}>
        Start Anonymous Chat
      </button>
    </div>
  );
};

export default LandingPage;
