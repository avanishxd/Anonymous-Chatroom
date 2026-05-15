import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import 'package:lucide_icons/lucide_icons.dart';
import '../utils/api_base.dart';
import 'chat_page.dart';

class Interest {
  final String id;
  final String name;
  final IconData icon;

  Interest(this.id, this.name, this.icon);
}

final List<Interest> interests = [
  Interest('technology', 'Technology', LucideIcons.code),
  Interest('movies', 'Movies', LucideIcons.film),
  Interest('music', 'Music', LucideIcons.music),
  Interest('gaming', 'Gaming', LucideIcons.gamepad),
  Interest('mental-health', 'Mental Health', LucideIcons.heart),
  Interest('career', 'Career', LucideIcons.briefcase),
  Interest('relationships', 'Relationships', LucideIcons.users),
  Interest('random', 'Random', LucideIcons.shuffle),
];

class InterestPage extends StatefulWidget {
  const InterestPage({Key? key}) : super(key: key);

  @override
  State<InterestPage> createState() => _InterestPageState();
}

class _InterestPageState extends State<InterestPage> {
  Interest? selectedInterest;
  bool isLoading = false;
  String errorMessage = "";
  final TextEditingController nameController = TextEditingController();

  Future<void> _findMatch(String displayName) async {
    if (selectedInterest == null) return;
    
    setState(() {
      isLoading = true;
      errorMessage = "";
    });

    final prefs = await SharedPreferences.getInstance();
    final fingerprint = prefs.getString('deviceHash') ?? "";
    
    if (fingerprint.isEmpty) {
      setState(() {
        errorMessage = "❌ Session initialization failed. Please restart the app.";
        isLoading = false;
      });
      return;
    }

    try {
      final payload = {
        "fingerprint": fingerprint,
        "interest": selectedInterest!.id,
        "recaptchaToken": "captcha-fallback",
        "captchaStatus": "fallback",
        "displayName": displayName.trim(),
      };

      final response = await http.post(
        Uri.parse('${getApiBase()}/api/match'),
        headers: {'Content-Type': 'application/json'},
        body: jsonEncode(payload),
      ).timeout(const Duration(seconds: 30));

      final data = jsonDecode(response.body);

      if (response.statusCode != 200) {
        setState(() {
          errorMessage = data['message'] ?? "❌ Unable to find a match. Please try again.";
          isLoading = false;
        });
        return;
      }

      if (data['matched'] == true) {
        // Ack match
        final ackRes = await http.post(
          Uri.parse('${getApiBase()}/api/match/ack'),
          headers: {'Content-Type': 'application/json'},
          body: jsonEncode({"fingerprint": fingerprint, "roomId": data['roomId']}),
        );
        
        final ackData = jsonDecode(ackRes.body);
        if (ackRes.statusCode != 200) {
          setState(() {
            errorMessage = ackData['message'] ?? "❌ Unable to confirm match. Please retry.";
            isLoading = false;
          });
          return;
        }

        if (!mounted) return;
        Navigator.pushReplacement(
          context,
          MaterialPageRoute(
            builder: (context) => ChatPage(
              roomId: ackData['roomId'] ?? data['roomId'],
              selfName: displayName.trim().isEmpty ? 'You' : displayName.trim(),
            ),
          ),
        );
      } else {
        setState(() {
          errorMessage = "❌ Match confirmation failed. Please try again.";
          isLoading = false;
        });
      }
    } catch (e) {
      setState(() {
        errorMessage = "⏳ No match available right now or connection error.";
        isLoading = false;
      });
    }
  }

  void _showNameModal() {
    if (selectedInterest == null) {
      setState(() {
        errorMessage = "⚠️ Please select an interest to continue.";
      });
      return;
    }
    
    showDialog(
      context: context,
      barrierDismissible: false,
      builder: (context) => AlertDialog(
        backgroundColor: const Color(0xFF111111),
        title: const Text("What should we call you?", style: TextStyle(color: Colors.white)),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Text(
              "Enter a temporary name for this chat session. It won't be saved.",
              style: TextStyle(color: Colors.grey, fontSize: 14),
            ),
            const SizedBox(height: 16),
            TextField(
              controller: nameController,
              maxLength: 20,
              style: const TextStyle(color: Colors.white),
              decoration: InputDecoration(
                hintText: "Enter your name...",
                hintStyle: const TextStyle(color: Colors.grey),
                filled: true,
                fillColor: const Color(0xFF222222),
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(8),
                  borderSide: BorderSide.none,
                ),
              ),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text("Cancel", style: TextStyle(color: Colors.grey)),
          ),
          ElevatedButton(
            style: ElevatedButton.styleFrom(backgroundColor: Colors.blueAccent),
            onPressed: () {
              if (nameController.text.trim().isNotEmpty) {
                Navigator.pop(context);
                _findMatch(nameController.text.trim());
              }
            },
            child: const Text("Continue", style: TextStyle(color: Colors.white)),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: const Color(0xFF050505),
      appBar: AppBar(
        backgroundColor: Colors.transparent,
        elevation: 0,
        iconTheme: const IconThemeData(color: Colors.white),
      ),
      body: Stack(
        children: [
          SingleChildScrollView(
            padding: const EdgeInsets.symmetric(horizontal: 20),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  "Choose an Interest to Chat",
                  style: TextStyle(fontSize: 28, fontWeight: FontWeight.bold, color: Colors.white),
                ),
                const SizedBox(height: 8),
                const Text(
                  "Select a topic you'd like to chat about. We'll match you with someone who shares the same interest.",
                  style: TextStyle(color: Colors.grey, fontSize: 16),
                ),
                const SizedBox(height: 24),
                GridView.builder(
                  shrinkWrap: true,
                  physics: const NeverScrollableScrollPhysics(),
                  gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
                    crossAxisCount: 2,
                    mainAxisSpacing: 16,
                    crossAxisSpacing: 16,
                    childAspectRatio: 1.2,
                  ),
                  itemCount: interests.length,
                  itemBuilder: (context, index) {
                    final interest = interests[index];
                    final isSelected = selectedInterest?.id == interest.id;
                    return GestureDetector(
                      onTap: () {
                        setState(() {
                          selectedInterest = interest;
                          errorMessage = "";
                        });
                      },
                      child: Container(
                        decoration: BoxDecoration(
                          color: isSelected ? Colors.blueAccent.withOpacity(0.2) : const Color(0xFF111111),
                          border: Border.all(
                            color: isSelected ? Colors.blueAccent : const Color(0xFF333333),
                            width: 2,
                          ),
                          borderRadius: BorderRadius.circular(16),
                        ),
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            Icon(interest.icon, color: isSelected ? Colors.blueAccent : Colors.grey, size: 36),
                            const SizedBox(height: 12),
                            Text(
                              interest.name,
                              style: TextStyle(
                                color: isSelected ? Colors.blueAccent : Colors.white,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ],
                        ),
                      ),
                    );
                  },
                ),
                const SizedBox(height: 24),
                if (errorMessage.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 16),
                    child: Text(
                      errorMessage,
                      style: const TextStyle(color: Colors.redAccent, fontSize: 14),
                    ),
                  ),
                SizedBox(
                  width: double.infinity,
                  height: 56,
                  child: ElevatedButton(
                    style: ElevatedButton.styleFrom(
                      backgroundColor: selectedInterest != null ? Colors.blueAccent : Colors.grey[800],
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
                    ),
                    onPressed: selectedInterest != null ? _showNameModal : null,
                    child: const Text(
                      'Find Someone to Chat',
                      style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold, color: Colors.white),
                    ),
                  ),
                ),
                const SizedBox(height: 40),
              ],
            ),
          ),
          if (isLoading)
            Container(
              color: Colors.black.withOpacity(0.8),
              child: const Center(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    CircularProgressIndicator(color: Colors.blueAccent),
                    SizedBox(height: 16),
                    Text("Finding Match...", style: TextStyle(color: Colors.white, fontSize: 18)),
                  ],
                ),
              ),
            ),
        ],
      ),
    );
  }
}
