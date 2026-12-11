import 'dart:convert';
import 'dart:typed_data';

import 'package:http/http.dart' as http;

import 'models.dart';

class ApiException implements Exception {
  ApiException(this.message);

  final String message;

  @override
  String toString() => message;
}

class ApiClient {
  ApiClient(this.passcode);

  static const baseUrl = String.fromEnvironment('API_URL');

  final String passcode;

  Future<List<Dataset>> datasets() async {
    final list = await _get('/datasets') as List;
    return [for (final item in list) Dataset.fromJson(item as Map<String, dynamic>)];
  }

  Future<List<Job>> jobs() async {
    final list = await _get('/jobs') as List;
    return [for (final item in list) Job.fromJson(item as Map<String, dynamic>)];
  }

  Future<JobResult> result(String jobId) async {
    final json = await _get('/jobs/$jobId/result') as Map<String, dynamic>;
    return JobResult.fromJson(json);
  }

  /// Registers the file, then sends its bytes straight to cloud storage.
  Future<String> uploadDataset(String name, String format, Uint8List bytes) async {
    final created = await _post('/datasets', {
      'name': name,
      'format': format,
      'sizeBytes': bytes.length,
    });
    final response = await http.put(Uri.parse(created['uploadUrl'] as String), body: bytes);
    if (response.statusCode != 200) {
      throw ApiException('Upload failed (${response.statusCode})');
    }
    return created['datasetId'] as String;
  }

  Future<void> createJob(
    String datasetId,
    String task, {
    Map<String, dynamic> params = const {},
    int workers = 2,
  }) async {
    await _post('/jobs', {
      'datasetId': datasetId,
      'task': task,
      'params': params,
      'workers': workers,
    });
  }

  Future<dynamic> _get(String path) async {
    return _decode(await http.get(Uri.parse('$baseUrl$path'), headers: _headers));
  }

  Future<Map<String, dynamic>> _post(String path, Map<String, dynamic> body) async {
    final response = await http.post(
      Uri.parse('$baseUrl$path'),
      headers: {..._headers, 'content-type': 'application/json'},
      body: jsonEncode(body),
    );
    return _decode(response) as Map<String, dynamic>;
  }

  Map<String, String> get _headers => {'x-passcode': passcode};

  dynamic _decode(http.Response response) {
    final body = response.body.isEmpty ? null : jsonDecode(utf8.decode(response.bodyBytes));
    if (response.statusCode >= 400) {
      final message = body is Map ? body['error'] ?? body['message'] : null;
      throw ApiException('${message ?? 'Request failed (${response.statusCode})'}');
    }
    return body;
  }
}
