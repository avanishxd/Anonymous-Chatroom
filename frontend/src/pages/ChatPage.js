import React, { useState, useEffect, useRef } from 'react';
import { useNavigate, Navigate } from 'react-router-dom';
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import { Send, LogOut, MessageSquare, Shield } from 'lucide-react';
import './ChatPage.css';
import { getApiBase, getWsBase } from '../utils/apiBase';

/**
 * ChatPage — Anonymous Chat UI
 *
 * IDENTITY RULES:
 *   selfId       = HMAC'd fingerprint hash (matches msg.sender for own messages)
 *   fingerprint  = raw device hash (used in API calls like /api/leave)
 *   selfName     = name entered by current user (from matchData.selfName)
 *   partnerName  = name received from partner's messages (msg.senderName where msg.sender !== selfId)
 */
const ChatPage = ({ matchData, fingerprint, selfId, sessionToken, onLeave }) => {
    const navigate = useNavigate();
    const [messages, setMessages] = useState([]);
    const [messageInput, setMessageInput] = useState('');
    const [connected, setConnected] = useState(false);
    const [matchStatusChecked, setMatchStatusChecked] = useState(false);
    const [matchStatusActive, setMatchStatusActive] = useState(false);
    const [partnerLeft, setPartnerLeft] = useState(false);
    const [partnerName, setPartnerName] = useState('Stranger');
    const stompClient = useRef(null);
    const messagesEndRef = useRef(null);
    const pendingAnalysisRef = useRef({});
    const hasPartnerLeftRef = useRef(false);  // dedup guard for PARTNER_LEFT events

    // Self name — from the name modal before matchmaking
    const selfName = matchData?.selfName || 'You';

    const scrollToBottom = () => {
        messagesEndRef.current?.scrollIntoView({ behavior: "smooth" });
    };

    useEffect(() => {
        if (messages.length > 0) scrollToBottom();
    }, [messages]);

    useEffect(() => {
        let cancelled = false;
        const validateMatchStatus = async () => {
            if (!matchData || !fingerprint) {
                if (!cancelled) {
                    setMatchStatusChecked(true);
                    setMatchStatusActive(false);
                }
                return;
            }
            try {
                const response = await fetch(
                    `${getApiBase()}/api/match/status?fingerprint=${encodeURIComponent(fingerprint)}`
                );
                if (!response.ok) {
                    if (!cancelled) {
                        setMatchStatusChecked(true);
                        setMatchStatusActive(false);
                    }
                    navigate('/');
                    return;
                }
                const data = await response.json();
                const active = data.status === 'ACTIVE' && data.roomId === matchData.roomId;
                if (!cancelled) {
                    setMatchStatusActive(active);
                    setMatchStatusChecked(true);
                }
                if (!active) {
                    navigate('/');
                }
            } catch (error) {
                if (!cancelled) {
                    setMatchStatusChecked(true);
                    setMatchStatusActive(false);
                }
                navigate('/');
            }
        };
        validateMatchStatus();
        return () => {
            cancelled = true;
        };
    }, [matchData, fingerprint, navigate]);

    useEffect(() => {
        if (!matchStatusChecked || !matchStatusActive) return;
        if (!matchData || !fingerprint || !selfId) return;

        let useFallback = false;
        let stabilityTimer = null;
        let isStable = false;
        const apiBase = getApiBase();
        const wsBase = getWsBase();

        const connectWS = () => {
            console.log(`[WS] Trying ${useFallback ? "SockJS" : "Native WebSocket"}`);
            
            const client = new Client({
                connectHeaders: { sessionToken },
                debug: (str) => console.log('[STOMP]', str),
                reconnectDelay: 0,
                heartbeatIncoming: 10000,
                heartbeatOutgoing: 10000,
            });

            if (!useFallback) {
                client.brokerURL = `${wsBase}/ws`;
            } else {
                client.webSocketFactory = () => new SockJS(`${apiBase}/ws-fallback`);
            }

            client.onConnect = async (frame) => {
                setConnected(true);
                console.log("[WS] Connected using", useFallback ? "SockJS" : "Native WS");
                
                // Mark connection as stable after 5 seconds to avoid falling back on later disconnects
                stabilityTimer = setTimeout(() => {
                    isStable = true;
                    console.log("[WS] Connection stable");
                }, 5000);

                // Fetch chat history
                try {
                    const res = await fetch(`${apiBase}/api/chat/history/${matchData.roomId}`, {
                        headers: { 'X-Session-Token': sessionToken }
                    });
                    if (res.ok) {
                        const history = await res.json();
                        if (history.length > 0) {
                            setMessages(history);
                            console.log(`[WS] Loaded ${history.length} messages from history`);

                            // Extract partner name from history
                            const partnerMsg = history.find(m => m.sender !== selfId && m.senderName);
                            if (partnerMsg) {
                                console.log('[IDENTITY] Partner name from history:', partnerMsg.senderName);
                                setPartnerName(partnerMsg.senderName);
                            }

                            // Check if partner already left
                            const hasLeft = history.some(m =>
                                (m.type === 'PARTNER_LEFT' || m.type === 'LEAVE') && m.sender !== selfId
                            );
                            if (hasLeft) setPartnerLeft(true);
                        }
                    }
                } catch (err) {
                    console.error('[WS] Failed to load chat history:', err);
                }

                // ===== SUBSCRIBE TO ROOM MESSAGES =====
                client.subscribe(`/topic/room/${matchData.roomId}`, (message) => {
                    const received = JSON.parse(message.body);
                    console.log('[WS] Received message:', received);

                    if (received.sender !== selfId && received.senderName) {
                        setPartnerName(received.senderName);
                    }

                    if (received.type === 'PARTNER_LEFT' && received.sender !== selfId) {
                        if (!hasPartnerLeftRef.current) {
                            hasPartnerLeftRef.current = true;
                            setPartnerLeft(true);
                        }
                    }

                    setMessages((prev) => {
                        let msg = received;
                        const pend = pendingAnalysisRef.current[msg.id];
                        if (pend) {
                            msg = {
                                ...msg,
                                toxicityScore: pend.toxicity_score,
                                sentiment: pend.sentiment,
                                intent: pend.intent,
                                confidence: pend.confidence,
                                flags: pend.flags,
                            };
                            delete pendingAnalysisRef.current[msg.id];
                        }
                        return [...prev, msg];
                    });
                });

                // ===== SUBSCRIBE TO REPUTATION UPDATES =====
                client.subscribe(`/topic/room/${matchData.roomId}/reputation`, (message) => {
                    const p = JSON.parse(message.body);
                    setMessages((prev) => {
                        const idx = prev.findIndex((m) => m.id === p.messageId);
                        if (idx === -1) {
                            pendingAnalysisRef.current[p.messageId] = p;
                            return prev;
                        }
                        return prev.map((m) =>
                            m.id === p.messageId
                                ? { 
                                    ...m, 
                                    toxicityScore: p.toxicity_score, 
                                    sentiment: p.sentiment, 
                                    intent: p.intent, 
                                    confidence: p.confidence, 
                                    flags: p.flags 
                                  }
                                : m
                        );
                    });
                });

                // ===== SEND JOIN EVENT =====
                client.publish({
                    destination: `/app/chat/${matchData.roomId}/addUser`,
                    body: JSON.stringify({
                        sender: fingerprint,
                        type: 'JOIN',
                        roomId: matchData.roomId
                    }),
                });
            };

            const triggerFallback = (reason) => {
                // Only fallback if:
                // 1. We haven't switched already
                // 2. The connection closed before becoming 'stable' (early failure)
                // 3. The client is still active (not an intentional disconnect)
                if (!useFallback && !isStable && client.active) {
                    console.log(`[WS] ${reason} → switching to SockJS fallback...`);
                    useFallback = true;
                    if (stabilityTimer) clearTimeout(stabilityTimer);
                    client.deactivate();
                    connectWS();
                }
            };

            client.onStompError = (frame) => {
                console.error('[WS ERROR] Broker error:', frame.headers['message']);
                triggerFallback("STOMP Error");
            };

            client.onWebSocketClose = () => {
                setConnected(false);
                console.warn('[WS CLOSED]');
                triggerFallback("Native WS Closed Early");
            };

            client.onWebSocketError = (event) => {
                console.error('[WS ERROR]', event);
                triggerFallback("Native WS Error");
            };

            client.activate();
            stompClient.current = client;
        };

        connectWS();

        return () => {
            if (stompClient.current) stompClient.current.deactivate();
        };
    }, [matchData, fingerprint, selfId, sessionToken, selfName, matchStatusChecked, matchStatusActive]);

    // ===== SEND CHAT MESSAGE =====
    const handleSendMessage = (e) => {
        e.preventDefault();
        if (messageInput.trim() && connected && !partnerLeft) {
            stompClient.current.publish({
                destination: `/app/chat/${matchData.roomId}/sendMessage`,
                body: JSON.stringify({
                    sender: fingerprint,
                    content: messageInput,
                    type: 'CHAT',
                    roomId: matchData.roomId
                }),
            });
            setMessageInput('');
        }
    };

    // ===== LEAVE CHAT =====
    const handleLeaveChat = async () => {
        try {
            // Call /api/leave FIRST — this broadcasts PARTNER_LEFT to remaining user
            await fetch(`${getApiBase()}/api/leave`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ fingerprint })
            });
        } catch (error) {
            console.error('[WS] Error leaving session:', error);
        }
        // Disconnect WebSocket after server has processed leave
        if (stompClient.current) {
            stompClient.current.deactivate();
            stompClient.current = null;
        }
        if (onLeave) onLeave();
        navigate('/');
    };

    // ===== CONTINUE (after partner left) — disconnect + go home =====
    const handleContinue = () => {
        // Disconnect WebSocket
        if (stompClient.current) {
            stompClient.current.deactivate();
            stompClient.current = null;
        }
        if (onLeave) onLeave();
        navigate('/');
    };

    if (!matchData) {
        return <Navigate to="/" />;
    }

    if (!matchStatusChecked) {
        return null;
    }
    if (!matchStatusActive) {
        return <Navigate to="/" />;
    }

    // Partner initials for avatar
    const partnerInitial = partnerName.charAt(0).toUpperCase();

    return (
        <div className="chat-container">
            {/* ====== HEADER — Partner profile + status ====== */}
            <header className="chat-header">
                <div className="header-left">
                    <div className="header-avatar">
                        <span className="header-avatar-initial">{partnerInitial}</span>
                    </div>
                    <div className="header-info">
                        <h1 className="header-partner-name">{partnerName}</h1>
                        <div className="header-status">
                            <div className={`status-dot ${connected && !partnerLeft ? 'online' : 'offline'}`}></div>
                            <span>{partnerLeft ? 'Disconnected' : connected ? 'Live Connection' : 'Connecting...'}</span>
                        </div>
                    </div>
                </div>
                <div className="header-right">
                    <span className="room-badge">{matchData.roomId.substring(0, 8)}</span>
                    <button className="leave-btn" onClick={handleLeaveChat}>
                        <LogOut size={18} />
                        <span>Leave</span>
                    </button>
                </div>
            </header>

            {/* ====== MESSAGES AREA ====== */}
            <main className="messages-area">
                <div className="messages-list">
                    {messages.length === 0 && (
                        <div className="chat-welcome">
                            <MessageSquare className="welcome-icon" size={48} />
                            <h2>You've been matched!</h2>
                            <p>Say hello to your anonymous partner. Remember to stay safe and respectful.</p>
                            <div className="security-tip">
                                <Shield size={14} />
                                <span>End-to-end anonymity enforced</span>
                            </div>
                        </div>
                    )}

                    {messages.map((msg, index) => {
                        // ===== SYSTEM: JOIN =====
                        if (msg.type === 'JOIN') {
                            const isSelf = msg.sender === selfId;
                            const name = isSelf ? selfName : (msg.senderName || 'Stranger');
                            return (
                                <div key={msg.id || `join-${index}`} className="system-message">
                                    <span>{isSelf ? 'You joined the chat' : `${name} joined the chat`}</span>
                                </div>
                            );
                        }

                        // ===== SYSTEM: PARTNER_LEFT / LEAVE =====
                        if (msg.type === 'PARTNER_LEFT' || msg.type === 'LEAVE') {
                            const name = msg.senderName || partnerName;
                            return (
                                <div key={msg.id || `leave-${index}`} className="system-message system-message-leave">
                                    <span>{msg.content || `${name} has left the chat`}</span>
                                </div>
                            );
                        }

                        // ===== CHAT MESSAGE BUBBLE =====
                        const isSelf = msg.sender === selfId;
                        const displayName = isSelf ? selfName : (msg.senderName || partnerName);
                        const displayInitial = displayName.charAt(0).toUpperCase();

                        const behavior =
                            msg.toxicityScore !== undefined && msg.toxicityScore !== null ? (
                                <span
                                    className="reputation-chip"
                                    data-score={msg.toxicityScore >= 0.8 ? "toxic" : msg.toxicityScore >= 0.4 ? "risky" : "safe"}
                                    title={`intent: ${msg.intent || 'neutral'} | sentiment: ${msg.sentiment || 'neutral'}`}
                                >
                                    {`${Math.round(msg.toxicityScore * 100)}% toxic`}
                                </span>
                            ) : null;

                        return (
                            <div key={msg.id || `msg-${index}-${msg.timestamp}`} className={`message-wrapper ${isSelf ? 'self' : 'partner'}`}>
                                {/* Partner avatar on left */}
                                {!isSelf && (
                                    <div className="msg-avatar msg-avatar-partner">
                                        <span className="msg-avatar-initial">{displayInitial}</span>
                                    </div>
                                )}
                                <div className="message-content">
                                    <span className="sender-label">{displayName}</span>
                                    <div className={`message-bubble ${isSelf ? 'bubble-self' : 'bubble-partner'}`}>
                                        {msg.content}
                                    </div>
                                    <div className="message-meta-row">
                                        <span className="message-time">
                                            {new Date(msg.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}
                                        </span>
                                        {behavior}
                                    </div>
                                </div>
                                {/* Self avatar on right */}
                                {isSelf && (
                                    <div className="msg-avatar msg-avatar-self">
                                        <span className="msg-avatar-initial">{displayInitial}</span>
                                    </div>
                                )}
                            </div>
                        );
                    })}
                    <div ref={messagesEndRef} />
                </div>
            </main>

            {/* ====== PARTNER LEFT BANNER ====== */}
            {partnerLeft && (
                <div className="partner-left-banner">
                    <span>{partnerName} has left the chat</span>
                    <button className="find-new-btn" onClick={handleContinue}>
                        Continue
                    </button>
                </div>
            )}

            {/* ====== FOOTER / INPUT ====== */}
            <footer className="chat-footer">
                <form className="message-form" onSubmit={handleSendMessage}>
                    <input
                        type="text"
                        placeholder={partnerLeft ? "Chat ended — partner left" : "Type an anonymous message..."}
                        value={messageInput}
                        onChange={(e) => setMessageInput(e.target.value)}
                        disabled={!connected || partnerLeft}
                    />
                    <button type="submit" className="send-btn" disabled={!connected || !messageInput.trim() || partnerLeft}>
                        <Send size={20} />
                    </button>
                </form>
            </footer>
        </div>
    );
};

export default ChatPage;
