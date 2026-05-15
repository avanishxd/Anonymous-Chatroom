import 'package:flutter/foundation.dart';

String getApiBase() {
  // Production backend — works for both web (Chrome) and mobile (APK)
  return 'https://api.avanish.online';
}

String getWsBase() {
  final httpBase = getApiBase();
  if (httpBase.startsWith('https://')) {
    return httpBase.replaceFirst('https://', 'wss://');
  }
  return httpBase.replaceFirst('http://', 'ws://');
}
