import React, { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import ReCAPTCHA from 'react-google-recaptcha';
import './InterestPage.css';

const INTERESTS = [
    { id: 'technology', name: 'Technology', icon: 'code' },
    { id: 'movies', name: 'Movies', icon: 'film' },
    { id: 'music', name: 'Music', icon: 'music' },
    { id: 'gaming', name: 'Gaming', icon: 'gamepad' },
    { id: 'mental-health', name: 'Mental Health', icon: 'heart' },
    { id: 'career', name: 'Career', icon: 'briefcase' },
    { id: 'relationships', name: 'Relationships', icon: 'users' },
    { id: 'random', name: 'Random', icon: 'shuffle' }
];

const InterestPage = ({ fingerprint, onMatch }) => {
    const navigate = useNavigate();
    const [selectedInterest, setSelectedInterest] = useState(null);
    const [recaptchaToken, setRecaptchaToken] = useState(null);
    const [isLoading, setIsLoading] = useState(false);

    useEffect(() => {
        // Redirect if no fingerprint
        if (!fingerprint) {
            navigate('/');
        }
    }, [fingerprint, navigate]);

    const handleInterestSelect = (interest) => {
        setSelectedInterest(interest);
    };

    const handleRecaptchaChange = (token) => {
        setRecaptchaToken(token);
    };

    const handleFindMatch = async () => {
        if (!selectedInterest || !recaptchaToken) {
            return;
        }

        setIsLoading(true);

        try {
            const response = await fetch(`${process.env.REACT_APP_API_URL}/api/match`, {
                method: 'POST',
                headers: {
                    'Content-Type': 'application/json',
                },
                body: JSON.stringify({
                    fingerprint,
                    interest: selectedInterest.id,
                    recaptchaToken
                })
            });

            const data = await response.json();

            if (response.ok && data.matched) {
                // Navigate to chat with match data
                onMatch(data);
                navigate('/chat');
            } else {
                // Handle error
                console.error('Matching failed:', data.message);
                setIsLoading(false);
            }
        } catch (error) {
            console.error('Error finding match:', error);
            setIsLoading(false);
        }
    };

    const getIcon = (iconName) => {
        const icons = {
            code: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <polyline points="16 18 22 12 16 6" />
                    <polyline points="8 6 2 12 8 18" />
                </svg>
            ),
            film: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <rect x="2" y="2" width="20" height="20" rx="2.18" ry="2.18" />
                    <line x1="7" y1="2" x2="7" y2="22" />
                    <line x1="17" y1="2" x2="17" y2="22" />
                    <line x1="2" y1="12" x2="22" y2="12" />
                    <line x1="2" y1="7" x2="7" y2="7" />
                    <line x1="2" y1="17" x2="7" y2="17" />
                    <line x1="17" y1="17" x2="22" y2="17" />
                    <line x1="17" y1="7" x2="22" y2="7" />
                </svg>
            ),
            music: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <path d="M9 18V5l12-2v13" />
                    <circle cx="6" cy="18" r="3" />
                    <circle cx="18" cy="16" r="3" />
                </svg>
            ),
            gamepad: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <line x1="6" y1="12" x2="10" y2="12" />
                    <line x1="8" y1="10" x2="8" y2="14" />
                    <line x1="15" y1="13" x2="15.01" y2="13" />
                    <line x1="18" y1="11" x2="18.01" y2="11" />
                    <rect x="2" y="6" width="20" height="12" rx="2" />
                </svg>
            ),
            heart: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <path d="M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 0 0 0-7.78z" />
                </svg>
            ),
            briefcase: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <rect x="2" y="7" width="20" height="14" rx="2" ry="2" />
                    <path d="M16 21V5a2 2 0 0 0-2-2h-4a2 2 0 0 0-2 2v16" />
                </svg>
            ),
            users: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2" />
                    <circle cx="9" cy="7" r="4" />
                    <path d="M23 21v-2a4 4 0 0 0-3-3.87" />
                    <path d="M16 3.13a4 4 0 0 1 0 7.75" />
                </svg>
            ),
            shuffle: (
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                    <polyline points="16 3 21 3 21 8" />
                    <line x1="4" y1="20" x2="21" y2="3" />
                    <polyline points="21 16 21 21 16 21" />
                    <line x1="15" y1="15" x2="21" y2="21" />
                    <line x1="4" y1="4" x2="9" y2="9" />
                </svg>
            )
        };
        return icons[iconName] || icons.shuffle;
    };

    const canProceed = selectedInterest && recaptchaToken;

    return (
        <div className="interest-page">
            {/* Header */}
            <div className="interest-header">
                <h1 className="interest-title">Choose an Interest to Chat</h1>
                <p className="interest-subtitle">
                    Select a topic you'd like to chat about. We'll match you with someone who shares the same interest.
                </p>
            </div>

            {/* Interest Grid */}
            <div className="interest-grid">
                {INTERESTS.map((interest) => (
                    <div
                        key={interest.id}
                        className={`interest-card ${selectedInterest?.id === interest.id ? 'selected' : ''}`}
                        onClick={() => handleInterestSelect(interest)}
                    >
                        <div className="icon">
                            {getIcon(interest.icon)}
                        </div>
                        <h3>{interest.name}</h3>
                    </div>
                ))}
            </div>

            {/* reCAPTCHA Section */}
            <div className="recaptcha-section">
                <div className="recaptcha-header">
                    <div className="icon">
                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                            <circle cx="12" cy="12" r="10" />
                            <path d="M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3" />
                            <line x1="12" y1="17" x2="12.01" y2="17" />
                        </svg>
                    </div>
                    <h3>Verify you're human to continue</h3>
                </div>
                <p className="recaptcha-description">
                    Your device is checked only to prevent abuse. No identity is stored.
                </p>
                <div className="recaptcha-container">
                    <ReCAPTCHA
                        sitekey={process.env.REACT_APP_RECAPTCHA_SITE_KEY}
                        onChange={handleRecaptchaChange}
                        theme="dark"
                    />
                </div>
            </div>

            {/* Find Button */}
            <button
                className={`find-button ${canProceed ? 'active' : ''}`}
                onClick={handleFindMatch}
                disabled={!canProceed}
            >
                Find Someone to Chat
            </button>

            {/* Loading Overlay */}
            {isLoading && (
                <div className="loading-overlay">
                    <div className="loading-spinner"></div>
                    <div className="loading-text">Finding your match...</div>
                    <div className="loading-subtext">This may take a few moments</div>
                </div>
            )}
        </div>
    );
};

export default InterestPage;
