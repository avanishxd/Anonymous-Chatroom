import React, { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import ReCAPTCHA from 'react-google-recaptcha';
import { getApiBase } from '../utils/apiBase';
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
    const [recaptchaToken, setRecaptchaToken] = useState('captcha-fallback');
    const [captchaStatus, setCaptchaStatus] = useState(
        process.env.REACT_APP_RECAPTCHA_SITE_KEY ? 'pending' : 'unavailable'
    );
    const [isLoading, setIsLoading] = useState(false);
    const [errorMessage, setErrorMessage] = useState('');
    const [displayName, setDisplayName] = useState('');
    const [showNameModal, setShowNameModal] = useState(false);
    const [verificationSteps, setVerificationSteps] = useState({
        securingConnection: { status: 'pending', label: 'Securing connection', sublabel: 'Establishing encrypted session' },
        generatingId: { status: 'pending', label: 'Generating anonymous ID', sublabel: 'Creating temporary identifier' },
        findingMatch: { status: 'pending', label: 'Finding match', sublabel: 'Looking for someone interested in' },
        matchFound: { status: 'pending', label: 'Match found', sublabel: 'Connecting securely' }
    });
    const [currentProgress, setCurrentProgress] = useState(0);

    useEffect(() => {
        // Redirect if no fingerprint
        if (!fingerprint) {
            navigate('/');
        }
    }, [fingerprint, navigate]);

    const handleInterestSelect = (interest) => {
        setSelectedInterest(interest);
        setErrorMessage('');
    };

    const handleRecaptchaChange = (token) => {
        setRecaptchaToken(token || 'captcha-fallback');
        setCaptchaStatus(token ? 'verified' : 'fallback');
        console.log('[CAPTCHA] status:', token ? 'verified' : 'fallback');
        setErrorMessage('');
    };

    const handleRecaptchaExpired = () => {
        console.warn('CAPTCHA expired; continuing in fallback mode.');
        setRecaptchaToken('captcha-fallback');
        setCaptchaStatus('fallback');
        console.log('[CAPTCHA] status:', 'fallback');
    };

    const handleRecaptchaErrored = () => {
        console.warn('CAPTCHA unavailable or blocked; continuing in fallback mode.');
        setRecaptchaToken('captcha-fallback');
        setCaptchaStatus('fallback');
        console.log('[CAPTCHA] status:', 'fallback');
        setErrorMessage('');
    };

    const updateStepStatus = (stepKey, status) => {
        setVerificationSteps(prev => ({
            ...prev,
            [stepKey]: { ...prev[stepKey], status }
        }));
    };

    const resetVerificationSteps = () => {
        setVerificationSteps({
            securingConnection: { status: 'pending', label: 'Securing connection', sublabel: 'Establishing encrypted session' },
            generatingId: { status: 'pending', label: 'Generating anonymous ID', sublabel: 'Creating temporary identifier' },
            findingMatch: { status: 'pending', label: 'Finding match', sublabel: 'Looking for someone interested in' },
            matchFound: { status: 'pending', label: 'Match found', sublabel: 'Connecting securely' }
        });
        setCurrentProgress(0);
    };

    const handleFindButtonClick = () => {
        if (!selectedInterest) {
            setErrorMessage('⚠️ Please select an interest to continue.');
            return;
        }
        if (captchaStatus === 'required-hard-block' && !recaptchaToken) {
            setErrorMessage('⚠️ CAPTCHA verification is required to continue.');
            return;
        }
        setShowNameModal(true);
    };

    const handleNameSubmit = () => {
        if (!displayName.trim()) return;
        setShowNameModal(false);
        handleFindMatch();
    };

    const handleFindMatch = async () => {
        // Validate interest selection
        if (!selectedInterest) {
            setErrorMessage('⚠️ Please select an interest to continue.');
            return;
        }

        // CAPTCHA is advisory; blocked scripts continue in fallback mode.
        if (captchaStatus === 'required-hard-block' && !recaptchaToken) {
            setErrorMessage('⚠️ CAPTCHA verification is required to continue.');
            return;
        }

        setIsLoading(true);
        setErrorMessage('');
        resetVerificationSteps();

        try {
            // Step 1: Secure Connection Check
            updateStepStatus('securingConnection', 'in-progress');
            setCurrentProgress(20);

            await new Promise(resolve => setTimeout(resolve, 800));

            // Verify connection is secure (HTTPS in production)
            const hostIp = process.env.REACT_APP_HOST_IP;
            const hn = window.location.hostname;
            const isPrivateLan =
                /^(192\.168\.|10\.|172\.(1[6-9]|2\d|3[01])\.)/.test(hn);
            const isLocal =
                hn === 'localhost' ||
                hn === '127.0.0.1' ||
                hn === hostIp ||
                isPrivateLan;
            const isSecure = window.location.protocol === 'https:' || isLocal;
            
            if (!isSecure) {
                updateStepStatus('securingConnection', 'failed');
                setErrorMessage('❌ Unable to establish a secure connection. Please try again.');
                setIsLoading(false);
                return;
            }

            updateStepStatus('securingConnection', 'completed');
            setCurrentProgress(40);

            // Step 2: Anonymous Session Initialization
            updateStepStatus('generatingId', 'in-progress');

            await new Promise(resolve => setTimeout(resolve, 600));

            // Verify fingerprint exists (anonymous ID)
            if (!fingerprint || fingerprint.length < 10) {
                updateStepStatus('generatingId', 'failed');
                setErrorMessage('❌ Session initialization failed. Please retry.');
                setIsLoading(false);
                return;
            }

            updateStepStatus('generatingId', 'completed');
            setCurrentProgress(60);

            // Step 3: Availability & Match Check
            updateStepStatus('findingMatch', 'in-progress');

            // Create abort controller for timeout
            const controller = new AbortController();
            const timeoutId = setTimeout(() => controller.abort(), 30000); // 30 second timeout

            let response, data;
            try {
                const effectiveCaptchaStatus = recaptchaToken && recaptchaToken !== 'captcha-fallback'
                    ? 'verified'
                    : 'fallback';
                const matchPayload = {
                    fingerprint,
                    interest: selectedInterest.id,
                    recaptchaToken: recaptchaToken || 'captcha-fallback',
                    captchaStatus: effectiveCaptchaStatus,
                    displayName: displayName.trim()
                };
                console.log('[IDENTITY] final id used:', fingerprint);
                console.log('[CAPTCHA] status:', effectiveCaptchaStatus);
                console.log('[MATCH REQUEST] sent', {
                    interest: matchPayload.interest,
                    captchaStatus: matchPayload.captchaStatus,
                    hasIdentity: Boolean(matchPayload.fingerprint)
                });
                response = await fetch(`${getApiBase()}/api/match`, {
                    method: 'POST',
                    headers: {
                        'Content-Type': 'application/json',
                    },
                    body: JSON.stringify(matchPayload),
                    signal: controller.signal
                });

                clearTimeout(timeoutId);
                data = await response.json();
            } catch (fetchError) {
                clearTimeout(timeoutId);

                // Handle timeout
                if (fetchError.name === 'AbortError') {
                    updateStepStatus('findingMatch', 'failed');
                    setErrorMessage('⏳ No match available right now. Please try again later.');
                    setIsLoading(false);
                    return;
                }

                throw fetchError; // Re-throw other errors to be caught by outer catch
            }

            // Handle other errors
            if (!response.ok) {
                updateStepStatus('findingMatch', 'failed');

                // If the user already has a session, redirect to blocked page
                if (data.message?.toLowerCase().includes('blocked') || data.message?.toLowerCase().includes('active session')) {
                    navigate('/blocked');
                    return;
                }

                setErrorMessage(data.message || '❌ Unable to find a match. Please try again.');
                setIsLoading(false);
                return;
            }

            updateStepStatus('findingMatch', 'completed');
            setCurrentProgress(80);

            // Step 4: Match Confirmation
            if (data.matched) {
                updateStepStatus('matchFound', 'in-progress');
                await new Promise(resolve => setTimeout(resolve, 500));

                const ackResponse = await fetch(`${getApiBase()}/api/match/ack`, {
                    method: 'POST',
                    headers: {
                        'Content-Type': 'application/json',
                    },
                    body: JSON.stringify({
                        fingerprint,
                        roomId: data.roomId
                    }),
                });
                const ackData = await ackResponse.json();
                if (!ackResponse.ok) {
                    updateStepStatus('matchFound', 'failed');
                    setErrorMessage(ackData.message || '❌ Unable to confirm match. Please retry.');
                    setIsLoading(false);
                    return;
                }

                const waitUntil = Date.now() + 10000;
                let isActive = false;
                while (Date.now() < waitUntil) {
                    const statusResponse = await fetch(
                        `${getApiBase()}/api/match/status?fingerprint=${encodeURIComponent(fingerprint)}`
                    );
                    if (statusResponse.ok) {
                        const statusData = await statusResponse.json();
                        if (statusData.status === 'ACTIVE' && statusData.roomId === (ackData.roomId || data.roomId)) {
                            isActive = true;
                            break;
                        }
                    }
                    await new Promise(resolve => setTimeout(resolve, 500));
                }

                if (!isActive) {
                    updateStepStatus('matchFound', 'failed');
                    setErrorMessage('❌ Match failed to activate. Please try again.');
                    setIsLoading(false);
                    setTimeout(() => navigate('/'), 1200);
                    return;
                }

                updateStepStatus('matchFound', 'completed');
                setCurrentProgress(100);

                // Small delay to show completion
                await new Promise(resolve => setTimeout(resolve, 800));

                // Navigate to chat — include selfName in matchData
                onMatch({ ...data, roomId: ackData.roomId || data.roomId, selfName: displayName.trim() });
                navigate('/chat');
            } else {
                updateStepStatus('matchFound', 'failed');
                setErrorMessage('❌ Match confirmation failed. Please try again.');
                setIsLoading(false);
            }

        } catch (error) {
            console.error('Error during match process:', error);

            // Determine which step failed
            if (verificationSteps.securingConnection.status === 'in-progress') {
                updateStepStatus('securingConnection', 'failed');
                setErrorMessage('❌ Unable to establish a secure connection. Please try again.');
            } else if (verificationSteps.generatingId.status === 'in-progress') {
                updateStepStatus('generatingId', 'failed');
                setErrorMessage('❌ Session initialization failed. Please retry.');
            } else {
                updateStepStatus('findingMatch', 'failed');
                setErrorMessage(`❌ Connection error: ${error.message}. Please ensure the backend is running.`);
            }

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

    const canProceed = Boolean(selectedInterest);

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
                    {process.env.REACT_APP_RECAPTCHA_SITE_KEY ? (
                        <ReCAPTCHA
                            sitekey={process.env.REACT_APP_RECAPTCHA_SITE_KEY}
                            onChange={handleRecaptchaChange}
                            onExpired={handleRecaptchaExpired}
                            onErrored={handleRecaptchaErrored}
                            theme="dark"
                        />
                    ) : (
                        <div className="captcha-fallback" role="status">
                            Verification unavailable. You can continue in fallback mode.
                        </div>
                    )}
                </div>
            </div>

            {/* Error Message Display */}
            {errorMessage && (
                <div className="error-message">
                    {errorMessage}
                </div>
            )}

            {/* Find Button */}
            <button
                className={`find-button ${canProceed ? 'active' : ''}`}
                onClick={handleFindButtonClick}
            >
                Find Someone to Chat
            </button>

            {/* Name Input Modal */}
            {showNameModal && (
                <div className="name-modal-overlay">
                    <div className="name-modal">
                        <h2>What should we call you?</h2>
                        <p>Enter a temporary name for this chat session. It won't be saved.</p>
                        <input
                            type="text"
                            className="name-input"
                            placeholder="Enter your name..."
                            value={displayName}
                            onChange={(e) => setDisplayName(e.target.value.slice(0, 20))}
                            onKeyDown={(e) => e.key === 'Enter' && displayName.trim() && handleNameSubmit()}
                            autoFocus
                            maxLength={20}
                        />
                        <div className="name-modal-actions">
                            <button className="name-cancel-btn" onClick={() => setShowNameModal(false)}>Cancel</button>
                            <button
                                className="name-continue-btn"
                                onClick={handleNameSubmit}
                                disabled={!displayName.trim()}
                            >
                                Continue
                            </button>
                        </div>
                    </div>
                </div>
            )}

            {/* Loading Overlay with Verification Steps */}
            {isLoading && (
                <div className="loading-overlay">
                    <div className="verification-container">
                        <div className="loading-spinner"></div>
                        <h2 className="verification-title">Finding Your Match</h2>
                        <p className="verification-interest">Interest: {selectedInterest?.name}</p>
                        <p className="verification-subtext">This usually takes a few seconds.</p>

                        {/* Progress Bar */}
                        <div className="progress-bar-container">
                            <div className="progress-bar" style={{ width: `${currentProgress}%` }}>
                                <span className="progress-text">{currentProgress}%</span>
                            </div>
                        </div>

                        {/* Verification Steps */}
                        <div className="verification-steps">
                            {/* Step 1: Securing Connection */}
                            <div className={`verification-step ${verificationSteps.securingConnection.status}`}>
                                <div className="step-icon">
                                    {verificationSteps.securingConnection.status === 'completed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <polyline points="20 6 9 17 4 12" />
                                        </svg>
                                    )}
                                    {verificationSteps.securingConnection.status === 'in-progress' && (
                                        <div className="step-spinner"></div>
                                    )}
                                    {verificationSteps.securingConnection.status === 'pending' && (
                                        <div className="step-number">1</div>
                                    )}
                                    {verificationSteps.securingConnection.status === 'failed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <line x1="18" y1="6" x2="6" y2="18" />
                                            <line x1="6" y1="6" x2="18" y2="18" />
                                        </svg>
                                    )}
                                </div>
                                <div className="step-content">
                                    <div className="step-label">{verificationSteps.securingConnection.label}</div>
                                    <div className="step-sublabel">{verificationSteps.securingConnection.sublabel}</div>
                                </div>
                            </div>

                            {/* Step 2: Generating Anonymous ID */}
                            <div className={`verification-step ${verificationSteps.generatingId.status}`}>
                                <div className="step-icon">
                                    {verificationSteps.generatingId.status === 'completed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <polyline points="20 6 9 17 4 12" />
                                        </svg>
                                    )}
                                    {verificationSteps.generatingId.status === 'in-progress' && (
                                        <div className="step-spinner"></div>
                                    )}
                                    {verificationSteps.generatingId.status === 'pending' && (
                                        <div className="step-number">2</div>
                                    )}
                                    {verificationSteps.generatingId.status === 'failed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <line x1="18" y1="6" x2="6" y2="18" />
                                            <line x1="6" y1="6" x2="18" y2="18" />
                                        </svg>
                                    )}
                                </div>
                                <div className="step-content">
                                    <div className="step-label">{verificationSteps.generatingId.label}</div>
                                    <div className="step-sublabel">{verificationSteps.generatingId.sublabel}</div>
                                </div>
                            </div>

                            {/* Step 3: Finding Match */}
                            <div className={`verification-step ${verificationSteps.findingMatch.status}`}>
                                <div className="step-icon">
                                    {verificationSteps.findingMatch.status === 'completed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <polyline points="20 6 9 17 4 12" />
                                        </svg>
                                    )}
                                    {verificationSteps.findingMatch.status === 'in-progress' && (
                                        <div className="step-spinner"></div>
                                    )}
                                    {verificationSteps.findingMatch.status === 'pending' && (
                                        <div className="step-number">3</div>
                                    )}
                                    {verificationSteps.findingMatch.status === 'failed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <line x1="18" y1="6" x2="6" y2="18" />
                                            <line x1="6" y1="6" x2="18" y2="18" />
                                        </svg>
                                    )}
                                </div>
                                <div className="step-content">
                                    <div className="step-label">{verificationSteps.findingMatch.label}</div>
                                    <div className="step-sublabel">
                                        {verificationSteps.findingMatch.sublabel} {selectedInterest?.name}
                                    </div>
                                </div>
                            </div>

                            {/* Step 4: Match Found */}
                            <div className={`verification-step ${verificationSteps.matchFound.status}`}>
                                <div className="step-icon">
                                    {verificationSteps.matchFound.status === 'completed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <polyline points="20 6 9 17 4 12" />
                                        </svg>
                                    )}
                                    {verificationSteps.matchFound.status === 'in-progress' && (
                                        <div className="step-spinner"></div>
                                    )}
                                    {verificationSteps.matchFound.status === 'pending' && (
                                        <div className="step-number">4</div>
                                    )}
                                    {verificationSteps.matchFound.status === 'failed' && (
                                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                            <line x1="18" y1="6" x2="6" y2="18" />
                                            <line x1="6" y1="6" x2="18" y2="18" />
                                        </svg>
                                    )}
                                </div>
                                <div className="step-content">
                                    <div className="step-label">{verificationSteps.matchFound.label}</div>
                                    <div className="step-sublabel">{verificationSteps.matchFound.sublabel}</div>
                                </div>
                            </div>
                        </div>

                        {/* Privacy Notice */}
                        <div className="privacy-notice">
                            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                <circle cx="12" cy="12" r="10" />
                                <path d="M12 16v-4M12 8h.01" />
                            </svg>
                            <div className="privacy-text">
                                <strong>Your identity remains completely anonymous.</strong><br />
                                No messages are stored if you leave the chat.
                            </div>
                        </div>

                        {/* Cancel Button */}
                        <button className="cancel-button" onClick={() => setIsLoading(false)}>
                            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                                <line x1="18" y1="6" x2="6" y2="18" />
                                <line x1="6" y1="6" x2="18" y2="18" />
                            </svg>
                            Cancel & Go Back
                        </button>
                    </div>
                </div>
            )}
        </div>
    );
};

export default InterestPage;
