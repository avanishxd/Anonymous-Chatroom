import React from 'react';
import { useNavigate, Navigate } from 'react-router-dom';

const ChatPage = ({ matchData }) => {
    const navigate = useNavigate();

    if (!matchData) {
        return <Navigate to="/" />;
    }

    return (
        <div style={{
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            justifyContent: 'center',
            height: '100vh',
            color: 'var(--text-primary)',
            textAlign: 'center',
            background: 'var(--bg-primary)'
        }}>
            <h1>Chat Page</h1>
            <p style={{ color: 'var(--text-secondary)', margin: '1rem 0' }}>
                Room ID: <code style={{ color: 'var(--accent-primary)' }}>{matchData.roomId}</code>
            </p>
            <p>Connected!</p>
            <button
                onClick={() => navigate('/')}
                style={{
                    marginTop: '20px',
                    padding: '10px 20px',
                    background: 'var(--btn-primary-bg)',
                    color: 'var(--btn-primary-text)',
                    border: 'none',
                    borderRadius: 'var(--radius-sm)',
                    cursor: 'pointer',
                    fontWeight: 500
                }}
            >
                Leave Chat
            </button>
        </div>
    );
};

export default ChatPage;
