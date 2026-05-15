import 'dart:convert';
import 'package:crypto/crypto.dart';
import 'package:device_info_plus/device_info_plus.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:uuid/uuid.dart';
import 'package:flutter/foundation.dart';

Future<String> generateDeviceFingerprint() async {
  final prefs = await SharedPreferences.getInstance();
  String? cached = prefs.getString('device_fingerprint');
  if (cached != null) return cached;

  final deviceInfo = DeviceInfoPlugin();
  String components = '';

  try {
    if (kIsWeb) {
      final webInfo = await deviceInfo.webBrowserInfo;
      components = '${webInfo.vendor}-${webInfo.userAgent}-${webInfo.hardwareConcurrency}';
    } else {
      components = const Uuid().v4();
    }
  } catch (e) {
    components = const Uuid().v4();
  }

  final bytes = utf8.encode(components);
  final digest = sha256.convert(bytes);
  final hash = digest.toString();
  
  await prefs.setString('device_fingerprint', hash);
  return hash;
}
