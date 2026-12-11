import 'package:material_ui/material_ui.dart';

class ColumnInfo {
  ColumnInfo.fromJson(Map<String, dynamic> json)
    : name = json['name'] as String,
      type = json['type'] as String;

  final String name;
  final String type;
}

class Dataset {
  Dataset.fromJson(Map<String, dynamic> json)
    : id = json['id'] as String,
      name = json['name'] as String,
      format = json['format'] as String,
      sizeBytes = (json['sizeBytes'] as num).toInt(),
      createdAt = DateTime.tryParse(json['createdAt'] as String? ?? ''),
      columns = [
        for (final column in json['columns'] as List)
          ColumnInfo.fromJson(column as Map<String, dynamic>),
      ];

  final String id;
  final String name;
  final String format;
  final int sizeBytes;
  final DateTime? createdAt;
  final List<ColumnInfo> columns;
}

class Job {
  Job.fromJson(Map<String, dynamic> json)
    : id = json['jobId'] as String,
      datasetId = json['datasetId'] as String,
      datasetName = json['datasetName'] as String,
      task = json['task'] as String,
      workers = (json['workers'] as num).toInt(),
      status = json['status'] as String,
      createdAt = DateTime.parse(json['createdAt'] as String),
      startedAt = DateTime.tryParse(json['startedAt'] as String? ?? ''),
      completedAt = DateTime.tryParse(json['completedAt'] as String? ?? ''),
      durationSeconds = (json['durationSeconds'] as num?)?.toInt(),
      error = json['error'] as String?;

  final String id;
  final String datasetId;
  final String datasetName;
  final String task;
  final int workers;
  final String status;
  final DateTime createdAt;
  final DateTime? startedAt;
  final DateTime? completedAt;
  final int? durationSeconds;
  final String? error;

  bool get isFinished => status == 'completed' || status == 'failed';
}

class ResultTable {
  ResultTable.fromJson(Map<String, dynamic> json)
    : title = json['title'] as String,
      columns = [for (final column in json['columns'] as List) '$column'],
      rows = [for (final row in json['rows'] as List) row as List<dynamic>];

  final String title;
  final List<String> columns;
  final List<List<dynamic>> rows;
}

class ResultChart {
  ResultChart.fromJson(Map<String, dynamic> json)
    : table = (json['table'] as num).toInt(),
      x = (json['x'] as num).toInt(),
      y = (json['y'] as num).toInt();

  final int table;
  final int x;
  final int y;
}

class Download {
  Download.fromJson(Map<String, dynamic> json)
    : name = json['name'] as String,
      url = json['url'] as String;

  final String name;
  final String url;
}

class JobResult {
  JobResult.fromJson(Map<String, dynamic> json)
    : summary = json['summary'] as Map<String, dynamic>,
      taskSeconds = (json['taskSeconds'] as num).toDouble(),
      tables = [
        for (final table in json['tables'] as List)
          ResultTable.fromJson(table as Map<String, dynamic>),
      ],
      chart = json['chart'] == null
          ? null
          : ResultChart.fromJson(json['chart'] as Map<String, dynamic>),
      downloads = [
        for (final file in json['downloads'] as List)
          Download.fromJson(file as Map<String, dynamic>),
      ];

  final Map<String, dynamic> summary;
  final double taskSeconds;
  final List<ResultTable> tables;
  final ResultChart? chart;
  final List<Download> downloads;
}

String formatValue(Object? value) {
  if (value == null) return '—';
  if (value is double && value != value.roundToDouble()) {
    return value.toStringAsFixed(4);
  }
  if (value is String) {
    return value.replaceFirstMapped(RegExp(r'(\d{2}:\d{2}:\d{2})\.0$'), (match) => match[1]!);
  }
  return '$value';
}

String humanizeKey(String key) {
  final spaced = key.replaceAllMapped(RegExp(r'(?<=[a-z])(?=[A-Z])'), (_) => ' ').toLowerCase();
  return spaced.isEmpty ? spaced : spaced[0].toUpperCase() + spaced.substring(1);
}

int _decimals(double value) {
  final full = double.parse(value.toStringAsFixed(4));
  for (var d = 2; d < 4; d++) {
    if (double.parse(value.toStringAsFixed(d)) == full) return d;
  }
  return 4;
}

/// Formats every number in a column with the same number of decimals.
String Function(Object?) columnFormatter(List<List<dynamic>> rows, int column) {
  var decimals = -1;
  for (final row in rows) {
    final value = row[column];
    if (value is double && value != value.roundToDouble()) {
      final needed = _decimals(value);
      if (needed > decimals) decimals = needed;
    }
  }
  if (decimals < 0) return formatValue;
  return (value) => value is num ? value.toStringAsFixed(decimals) : formatValue(value);
}

EdgeInsets pagePadding(BuildContext context) {
  final side = (MediaQuery.sizeOf(context).width - 960) / 2;
  return EdgeInsets.symmetric(horizontal: side < 16 ? 16 : side, vertical: 16);
}

String formatSize(int bytes) {
  if (bytes < 1024) return '$bytes B';
  if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KB';
  return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
}
