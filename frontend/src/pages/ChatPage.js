import React, { useState, useEffect, useRef } from 'react';
import { useNavigate, Navigate } from 'react-router-dom';
import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import { Send, LogOut, User, MessageSquare, Shield } from 'lucide-react';
import './ChatPage.css';
import { getApiBase } from '../utils/apiBase';

const ChatPage = ({ matchData, fingerprint, sessionToken, onLeave }) => {
    const navigate = useNavigate();
    const [messages, setMessages] = useState([]);
    const [messageInput, setMessageInput] = useState('');
    const [connected, setConnected] = useState(false);
    const stompClient = useRef(null);
    const messagesEndRef = useRef(null);
    /** AI moderation may arrive before the CHAT row is appended; stash and merge when the message appears. */
    const pendingAnalysisRef = useRef({});

    const scrollToBottom = () => {
        messagesEndRef.current?.scrollIntoView({ behavior: "smooth" });
    };

    useEffect(() => {
        if (messages.length > 0) {
            scrollToBottom();
        }
    }, [messages]);

    useEffect(() => {
        if (!matchData || !fingerprint) return;

        const apiBase = getApiBase();
        const client = new Client({
            webSocketFactory: () => new SockJS(`${apiBase}/ws`),
            connectHeaders: {
                sessionToken: sessionToken
            },
            debug: (str) => {
                console.log(str);
            },
            reconnectDelay: 5000,
            heartbeatIncoming: 10000,
            heartbeatOutgoing: 10000,
        });

        client.onConnect = async (frame) => {
            setConnected(true);
            console.log('Connected: ' + frame);

            // Fetch chat history from Redis (supports reconnection within TTL window)
            try {
                const historyResponse = await fetch(`${apiBase}/api/chat/history/${matchData.roomId}`, {
                    headers: {
                        'X-Session-Token': sessionToken
                    }
                });
                if (historyResponse.ok) {
                    const history = await historyResponse.json();
                    if (history.length > 0) {
                        setMessages(history);
                        console.log(`Loaded ${history.length} messages from history`);
                    }
                }
            } catch (err) {
                console.error('Failed to load chat history:', err);
            }

            // Subscribe to live messages
            client.subscribe(`/topic/room/${matchData.roomId}`, (message) => {
                const receivedMessage = JSON.parse(message.body);
                setMessages((prev) => {
                    let msg = receivedMessage;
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
                                flags: p.flags,
                            }
                            : m
                    );
                });
            });

            // Notify others that we've joined
            client.publish({
                destination: `/app/chat/${matchData.roomId}/addUser`,
                body: JSON.stringify({
                    sender: fingerprint,
                    type: 'JOIN',
                    roomId: matchData.roomId
                }),
            });
        };

        client.onStompError = (frame) => {
            console.error('Broker reported error: ' + frame.headers['message']);
            console.error('Additional details: ' + frame.body);
        };

        client.onDisconnect = (frame) => {
            setConnected(false);
            console.warn('[WS] STOMP disconnected', frame);
        };

        client.onWebSocketError = (event) => {
            console.error('[WS] WebSocket error', event);
        };

        client.onWebSocketClose = (event) => {
            setConnected(false);
            console.warn('[WS] WebSocket closed', event);
        };

        client.activate();
        stompClient.current = client;

        return () => {
            if (stompClient.current) {
                stompClient.current.deactivate();
            }
        };
    }, [matchData, fingerprint, sessionToken]);

    const handleSendMessage = (e) => {
        e.preventDefault();
        if (messageInput.trim() && connected) {
            const chatMessage = {
                sender: fingerprint,
                content: messageInput,
                type: 'CHAT',
                roomId: matchData.roomId
            };

            stompClient.current.publish({
                destination: `/app/chat/${matchData.roomId}/sendMessage`,
                body: JSON.stringify(chatMessage),
            });
            setMessageInput('');
        }
    };

    const handleLeaveChat = async () => {
        try {
            // Notify backend that session is ending
            await fetch(`${getApiBase()}/api/leave`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ fingerprint })
            });
        } catch (error) {
            console.error("Error leaving session:", error);
        }
        // Clear matchData from sessionStorage
        if (onLeave) onLeave();
        navigate('/');
    };

    if (!matchData) {
        return <Navigate to="/" />;
    }

    return (
        <div className="chat-container">
            {/* Header */}
            <header className="chat-header">
                <div className="header-left">
                    <div className="logo-icon">
                        <Shield size={20} />
                    </div>
                    <h1>Anonymous Room</h1>
                    <span className="room-badge">{matchData.roomId.substring(0, 8)}</span>
                </div>
                <div className="header-right">
                    <div className="status-indicator">
                        <div className={`status-dot ${connected ? 'online' : 'offline'}`}></div>
                        <span>{connected ? 'Live Connection' : 'Connecting...'}</span>
                    </div>
                    <button className="leave-btn" onClick={handleLeaveChat}>
                        <LogOut size={18} />
                        <span>Leave</span>
                    </button>
                </div>
            </header>

            {/* Messages Area */}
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
                        if (msg.type === 'JOIN') {
                            return (
                                <div key={msg.id || `join-${index}`} className="system-message">
                                    <span>{msg.sender === fingerprint ? 'You joined the chat' : 'Partner joined the chat'}</span>
                                </div>
                            );
                        }
                        if (msg.type === 'LEAVE') {
                            return (
                                <div key={msg.id || `leave-${index}`} className="system-message">
                                    <span>Partner has left the chat</span>
                                </div>
                            );
                        }

                        const isMe = msg.sender === fingerprint;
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
                            <div key={msg.id || `msg-${index}-${msg.timestamp}`} className={`message-wrapper ${isMe ? 'mine' : 'theirs'}`}>
                                {!isMe && (
                                    <div className="avatar partner-avatar">
                                        <User size={16} />
                                    </div>
                                )}
                                <div className="message-content">
                                    <div className="message-bubble">
                                        {msg.content}
                                    </div>
                                    <div className="message-meta-row">
                                        <span className="message-time">
                                            {new Date(msg.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}
                                        </span>
                                        {behavior}
                                    </div>
                                </div>
                                {isMe && (
                                    <div className="avatar my-avatar">
                                        <User size={16} />
                                    </div>
                                )}
                            </div>
                        );
                    })}
                    <div ref={messagesEndRef} />
                </div>
            </main>

            {/* Footer / Input */}
            <footer className="chat-footer">
                <form className="message-form" onSubmit={handleSendMessage}>
                    <input
                        type="text"
                        placeholder="Type an anonymous message..."
                        value={messageInput}
                        onChange={(e) => setMessageInput(e.target.value)}
                        disabled={!connected}
                    />
                    <button type="submit" className="send-btn" disabled={!connected || !messageInput.trim()}>
                        <Send size={20} />
                    </button>
                </form>
            </footer>
        </div>
    );
};

export default ChatPage;
