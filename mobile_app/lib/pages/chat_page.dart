import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:stomp_dart_client/stomp_dart_client.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:http/http.dart' as http;
import 'package:lucide_icons/lucide_icons.dart';
import '../utils/api_base.dart';

class ChatMessage {
  final String id;
  final String sender;
  final String? senderName;
  final String content;
  final String type;
  final int timestamp;
  double? toxicityScore;

  ChatMessage({
    required this.id,
    required this.sender,
    this.senderName,
    required this.content,
    required this.type,
    required this.timestamp,
    this.toxicityScore,
  });

  factory ChatMessage.fromJson(Map<String, dynamic> json) {
    return ChatMessage(
      id: json['id'] ?? DateTime.now().millisecondsSinceEpoch.toString(),
      sender: json['sender'] ?? '',
      senderName: json['senderName'],
      content: json['content'] ?? '',
      type: json['type'] ?? 'CHAT',
      timestamp: json['timestamp'] ?? DateTime.now().millisecondsSinceEpoch,
      toxicityScore: json['toxicityScore']?.toDouble(),
    );
  }
}

class ChatPage extends StatefulWidget {
  final String roomId;
  final String selfName;

  const ChatPage({Key? key, required this.roomId, required this.selfName}) : super(key: key);

  @override
  State<ChatPage> createState() => _ChatPageState();
}

class _ChatPageState extends State<ChatPage> {
  StompClient? stompClient;
  List<ChatMessage> messages = [];
  final TextEditingController messageController = TextEditingController();
  final ScrollController scrollController = ScrollController();
  
  bool isConnected = false;
  bool partnerLeft = false;
  String partnerName = "Stranger";
  String selfId = "";
  String fingerprint = "";

  @override
  void initState() {
    super.initState();
    _initChat();
  }

  Future<void> _initChat() async {
    final prefs = await SharedPreferences.getInstance();
    fingerprint = prefs.getString('deviceHash') ?? "";
    selfId = prefs.getString('selfId') ?? "";
    final sessionToken = prefs.getString('sessionToken') ?? "";

    if (fingerprint.isEmpty || selfId.isEmpty) {
      if (mounted) Navigator.pop(context);
      return;
    }

    // Load History
    try {
      final res = await http.get(
        Uri.parse('${getApiBase()}/api/chat/history/${widget.roomId}'),
        headers: {'X-Session-Token': sessionToken},
      );
      if (res.statusCode == 200) {
        final List<dynamic> history = jsonDecode(res.body);
        if (history.isNotEmpty) {
          setState(() {
            messages = history.map((e) => ChatMessage.fromJson(e)).toList();
            final partnerMsg = messages.where((m) => m.sender != selfId && m.senderName != null).lastOrNull;
            if (partnerMsg != null) partnerName = partnerMsg.senderName!;
            if (messages.any((m) => (m.type == 'PARTNER_LEFT' || m.type == 'LEAVE') && m.sender != selfId)) {
              partnerLeft = true;
            }
          });
          _scrollToBottom();
        }
      }
    } catch (e) {
      debugPrint("History load error: $e");
    }

    // Connect WebSocket
    stompClient = StompClient(
      config: StompConfig(
        url: '${getWsBase()}/ws',
        onConnect: onConnect,
        onStompError: (dynamic error) => debugPrint("Stomp Error: $error"),
        onWebSocketError: (dynamic error) => debugPrint("WS Error: $error"),
        stompConnectHeaders: {'sessionToken': sessionToken},
        webSocketConnectHeaders: {'sessionToken': sessionToken},
      ),
    );
    stompClient!.activate();
  }

  void onConnect(StompFrame frame) {
    setState(() => isConnected = true);
    
    stompClient!.subscribe(
      destination: '/topic/room/${widget.roomId}',
      callback: (StompFrame frame) {
        if (frame.body != null) {
          final data = jsonDecode(frame.body!);
          final msg = ChatMessage.fromJson(data);
          
          if (msg.sender != selfId && msg.senderName != null) {
            setState(() => partnerName = msg.senderName!);
          }
          if (msg.type == 'PARTNER_LEFT' && msg.sender != selfId) {
            setState(() => partnerLeft = true);
          }
          
          setState(() {
            messages.add(msg);
          });
          _scrollToBottom();
        }
      },
    );

    stompClient!.subscribe(
      destination: '/topic/room/${widget.roomId}/reputation',
      callback: (StompFrame frame) {
        if (frame.body != null) {
          final data = jsonDecode(frame.body!);
          final msgId = data['messageId'];
          setState(() {
            final idx = messages.indexWhere((m) => m.id == msgId);
            if (idx != -1) {
              messages[idx].toxicityScore = data['toxicity_score']?.toDouble();
            }
          });
        }
      },
    );

    stompClient!.send(
      destination: '/app/chat/${widget.roomId}/addUser',
      body: jsonEncode({
        "sender": fingerprint,
        "type": "JOIN",
        "roomId": widget.roomId
      }),
    );
  }

  void _sendMessage() {
    final text = messageController.text.trim();
    if (text.isNotEmpty && isConnected && !partnerLeft) {
      stompClient?.send(
        destination: '/app/chat/${widget.roomId}/sendMessage',
        body: jsonEncode({
          "sender": fingerprint,
          "content": text,
          "type": "CHAT",
          "roomId": widget.roomId
        }),
      );
      messageController.clear();
    }
  }

  Future<void> _leaveChat() async {
    try {
      await http.post(
        Uri.parse('${getApiBase()}/api/leave'),
        headers: {'Content-Type': 'application/json'},
        body: jsonEncode({"fingerprint": fingerprint}),
      );
    } catch (_) {}
    
    stompClient?.deactivate();
    if (mounted) Navigator.pop(context);
  }

  void _scrollToBottom() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (scrollController.hasClients) {
        scrollController.animateTo(
          scrollController.position.maxScrollExtent,
          duration: const Duration(milliseconds: 300),
          curve: Curves.easeOut,
        );
      }
    });
  }

  @override
  void dispose() {
    stompClient?.deactivate();
    messageController.dispose();
    scrollController.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: const Color(0xFF050505),
      appBar: AppBar(
        backgroundColor: const Color(0xFF111111),
        automaticallyImplyLeading: false,
        elevation: 1,
        title: Row(
          children: [
            CircleAvatar(
              backgroundColor: Colors.blueAccent,
              child: Text(
                partnerName.isNotEmpty ? partnerName[0].toUpperCase() : 'S',
                style: const TextStyle(color: Colors.white),
              ),
            ),
            const SizedBox(width: 12),
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(partnerName, style: const TextStyle(fontSize: 16, color: Colors.white)),
                Row(
                  children: [
                    Container(
                      width: 8, height: 8,
                      decoration: BoxDecoration(
                        color: partnerLeft ? Colors.red : (isConnected ? Colors.green : Colors.orange),
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 6),
                    Text(
                      partnerLeft ? 'Disconnected' : (isConnected ? 'Live' : 'Connecting...'),
                      style: const TextStyle(fontSize: 12, color: Colors.grey),
                    ),
                  ],
                ),
              ],
            ),
          ],
        ),
        actions: [
          TextButton.icon(
            onPressed: _leaveChat,
            icon: const Icon(LucideIcons.logOut, color: Colors.redAccent, size: 18),
            label: const Text('Leave', style: TextStyle(color: Colors.redAccent)),
          ),
        ],
      ),
      body: Column(
        children: [
          Expanded(
            child: ListView.builder(
              controller: scrollController,
              padding: const EdgeInsets.all(16),
              itemCount: messages.length,
              itemBuilder: (context, index) {
                final msg = messages[index];
                
                if (msg.type == 'JOIN') {
                  final isSelf = msg.sender == selfId;
                  final name = isSelf ? 'You' : (msg.senderName ?? 'Stranger');
                  return Center(
                    child: Container(
                      margin: const EdgeInsets.symmetric(vertical: 8),
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                      decoration: BoxDecoration(
                        color: const Color(0xFF222222),
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Text('$name joined the chat', style: const TextStyle(color: Colors.grey, fontSize: 12)),
                    ),
                  );
                }

                if (msg.type == 'PARTNER_LEFT' || msg.type == 'LEAVE') {
                  final name = msg.senderName ?? partnerName;
                  return Center(
                    child: Container(
                      margin: const EdgeInsets.symmetric(vertical: 8),
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                      decoration: BoxDecoration(
                        color: Colors.redAccent.withOpacity(0.2),
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Text(msg.content.isNotEmpty ? msg.content : '$name has left the chat', style: const TextStyle(color: Colors.redAccent, fontSize: 12)),
                    ),
                  );
                }

                final isSelf = msg.sender == selfId;
                
                return Align(
                  alignment: isSelf ? Alignment.centerRight : Alignment.centerLeft,
                  child: Container(
                    margin: const EdgeInsets.symmetric(vertical: 4),
                    padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
                    constraints: BoxConstraints(maxWidth: MediaQuery.of(context).size.width * 0.75),
                    decoration: BoxDecoration(
                      color: isSelf ? Colors.blueAccent : const Color(0xFF222222),
                      borderRadius: BorderRadius.circular(16).copyWith(
                        bottomRight: isSelf ? const Radius.circular(4) : const Radius.circular(16),
                        bottomLeft: isSelf ? const Radius.circular(16) : const Radius.circular(4),
                      ),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          msg.content,
                          style: const TextStyle(color: Colors.white, fontSize: 16),
                        ),
                        const SizedBox(height: 4),
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              DateTime.fromMillisecondsSinceEpoch(msg.timestamp).toString().substring(11, 16),
                              style: TextStyle(color: isSelf ? Colors.blue[100] : Colors.grey, fontSize: 10),
                            ),
                            if (msg.toxicityScore != null) ...[
                              const SizedBox(width: 8),
                              Container(
                                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                                decoration: BoxDecoration(
                                  color: msg.toxicityScore! >= 0.8
                                      ? Colors.redAccent.withOpacity(0.2)
                                      : msg.toxicityScore! >= 0.4
                                          ? Colors.orange.withOpacity(0.2)
                                          : Colors.green.withOpacity(0.2),
                                  borderRadius: BorderRadius.circular(10),
                                  border: Border.all(
                                    color: msg.toxicityScore! >= 0.8
                                        ? Colors.redAccent.withOpacity(0.5)
                                        : msg.toxicityScore! >= 0.4
                                            ? Colors.orange.withOpacity(0.5)
                                            : Colors.green.withOpacity(0.5),
                                    width: 1,
                                  ),
                                ),
                                child: Text(
                                  '${(msg.toxicityScore! * 100).round()}% toxic',
                                  style: TextStyle(
                                    color: msg.toxicityScore! >= 0.8
                                        ? Colors.redAccent
                                        : msg.toxicityScore! >= 0.4
                                            ? Colors.orange
                                            : Colors.green,
                                    fontSize: 10,
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                              ),
                            ]
                          ],
                        )
                      ],
                    ),
                  ),
                );
              },
            ),
          ),
          
          if (partnerLeft)
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(12),
              color: const Color(0xFF222222),
              child: ElevatedButton(
                style: ElevatedButton.styleFrom(backgroundColor: Colors.blueAccent),
                onPressed: () => Navigator.pop(context),
                child: const Text("Continue", style: TextStyle(color: Colors.white)),
              ),
            ),
            
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
            color: const Color(0xFF111111),
            child: Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: messageController,
                    enabled: isConnected && !partnerLeft,
                    style: const TextStyle(color: Colors.white),
                    decoration: InputDecoration(
                      hintText: partnerLeft ? "Chat ended" : "Type a message...",
                      hintStyle: const TextStyle(color: Colors.grey),
                      border: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(24),
                        borderSide: BorderSide.none,
                      ),
                      filled: true,
                      fillColor: const Color(0xFF222222),
                      contentPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 10),
                    ),
                    onSubmitted: (_) => _sendMessage(),
                  ),
                ),
                const SizedBox(width: 12),
                CircleAvatar(
                  backgroundColor: (isConnected && !partnerLeft) ? Colors.blueAccent : Colors.grey[800],
                  child: IconButton(
                    icon: const Icon(LucideIcons.send, color: Colors.white, size: 20),
                    onPressed: (isConnected && !partnerLeft) ? _sendMessage : null,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
