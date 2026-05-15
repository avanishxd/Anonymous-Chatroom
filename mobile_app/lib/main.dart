import 'package:flutter/material.dart';
import 'package:shared_preferences/shared_preferences.dart';
import '../utils/fingerprint.dart';
import '../utils/api_base.dart';
import 'package:http/http.dart' as http;
import 'dart:convert';
import 'pages/landing_page.dart';
import 'pages/blocked_page.dart';

void main() {
  runApp(const MyApp());
}

class MyApp extends StatefulWidget {
  const MyApp({Key? key}) : super(key: key);

  @override
  State<MyApp> createState() => _MyAppState();
}

class _MyAppState extends State<MyApp> {
  bool isLoading = true;
  bool isBlocked = false;
  String blockReason = "";
  String deviceHash = "";
  String sessionToken = "";

  @override
  void initState() {
    super.initState();
    _initDevice();
  }

  Future<void> _initDevice() async {
    try {
      final hash = await generateDeviceFingerprint();
      final apiBase = getApiBase();
      final initUrl = Uri.parse('$apiBase/api/session/init');

      final response = await http.post(
        initUrl,
        headers: {'Content-Type': 'application/json'},
        body: jsonEncode({'fingerprintHash': hash}),
      );

      if (response.statusCode == 200) {
        final data = jsonDecode(response.body);
        final prefs = await SharedPreferences.getInstance();
        await prefs.setString('sessionToken', data['sessionToken']);
        await prefs.setString('deviceHash', hash);
        await prefs.setString('selfId', data['fingerprintHash'] ?? "");
        setState(() {
          deviceHash = hash;
          sessionToken = data['sessionToken'];
          isLoading = false;
        });
      } else {
        setState(() {
          isBlocked = true;
          blockReason = 'Status code: ${response.statusCode}\nBody: ${response.body}';
          isLoading = false;
        });
      }
    } catch (e) {
      setState(() {
        isBlocked = true;
        blockReason = 'Exception: $e';
        isLoading = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Anonymous Chat',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        brightness: Brightness.dark,
        primaryColor: Colors.blueAccent,
        fontFamily: 'Inter',
      ),
      home: isLoading
          ? const Scaffold(
              backgroundColor: Color(0xFF050505),
              body: Center(child: CircularProgressIndicator(color: Colors.blueAccent)),
            )
          : isBlocked
              ? BlockedPage(reason: blockReason)
              : const LandingPage(),
    );
  }
}
