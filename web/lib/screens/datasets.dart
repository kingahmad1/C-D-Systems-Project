import 'dart:async';

import 'package:file_picker/file_picker.dart';
import 'package:material_ui/material_ui.dart';

import '../api_client.dart';
import '../models.dart';
import 'analytics.dart';
import 'prepare.dart';
import 'result.dart';

class DatasetsScreen extends StatefulWidget {
  const DatasetsScreen({super.key, required this.api});

  final ApiClient api;

  @override
  State<DatasetsScreen> createState() => _DatasetsScreenState();
}

class _DatasetsScreenState extends State<DatasetsScreen> {
  List<Dataset>? _datasets;
  List<Job> _jobs = [];
  Timer? _timer;
  String? _error;
  bool _uploading = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  Future<void> _load() async {
    _timer?.cancel();
    try {
      // Reading the jobs first updates their status, which fills in dataset columns.
      final jobs = await widget.api.jobs();
      final datasets = await widget.api.datasets();
      if (!mounted) return;
      setState(() {
        _jobs = jobs;
        _datasets = datasets;
        _error = null;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() => _error = '$e');
    }
    _timer?.cancel();
    if (_jobs.any((job) => !job.isFinished)) {
      _timer = Timer(const Duration(seconds: 5), _load);
    }
  }

  Future<void> _upload() async {
    final file = await FilePicker.pickFile(
      type: FileType.custom,
      allowedExtensions: ['csv', 'json', 'parquet'],
    );
    if (file == null || !mounted) return;
    setState(() => _uploading = true);
    try {
      final format = file.name.split('.').last.toLowerCase();
      final id = await widget.api.uploadDataset(file.name, format, await file.readAsBytes());
      await widget.api.createJob(id, 'profile');
    } catch (e) {
      _showMessage('$e');
    }
    if (!mounted) return;
    setState(() => _uploading = false);
    await _load();
  }

  Future<void> _profile(Dataset dataset) async {
    try {
      await widget.api.createJob(dataset.id, 'profile');
    } catch (e) {
      _showMessage('$e');
    }
    await _load();
  }

  /// Opens a screen that submits a job and returns true when it did.
  Future<void> _openForm(Widget screen) async {
    final submitted = await Navigator.of(context).push<bool>(
      MaterialPageRoute(builder: (_) => screen),
    );
    if (submitted != true) return;
    _showMessage('Job submitted. Follow it in the Jobs tab.');
    await _load();
  }

  void _showMessage(String message) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  @override
  Widget build(BuildContext context) {
    final datasets = _datasets;
    return ListView(
      padding: pagePadding(context),
      children: [
        Row(
          children: [
            FilledButton.icon(
              onPressed: _uploading ? null : _upload,
              icon: const Icon(Icons.upload_file),
              label: Text(_uploading ? 'Uploading…' : 'Upload dataset'),
            ),
            const SizedBox(width: 12),
            const Expanded(child: Text('CSV, JSON or Parquet, up to 200 MB')),
            IconButton(onPressed: _load, icon: const Icon(Icons.refresh), tooltip: 'Refresh'),
          ],
        ),
        const SizedBox(height: 12),
        if (_error != null) Text(_error!, style: TextStyle(color: Theme.of(context).colorScheme.error)),
        if (datasets == null && _error == null) const LinearProgressIndicator(),
        if (datasets != null && datasets.isEmpty) const Text('No datasets yet.'),
        for (final dataset in datasets ?? <Dataset>[]) _card(dataset),
      ],
    );
  }

  Widget _card(Dataset dataset) {
    // Jobs arrive newest first.
    final latest = _jobs
        .where((job) => job.datasetId == dataset.id && job.task == 'profile')
        .firstOrNull;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(dataset.name, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 4),
            Text(
              '${dataset.format.toUpperCase()} · ${formatSize(dataset.sizeBytes)}'
              '${dataset.createdAt == null ? '' : ' · Uploaded ${dataset.createdAt!.toLocal().toString().substring(0, 16)}'}'
              '${dataset.columns.isEmpty ? '' : ' · ${dataset.columns.length} columns'}',
            ),
            if (dataset.columns.isNotEmpty) ...[
              const SizedBox(height: 8),
              Wrap(
                spacing: 6,
                runSpacing: 6,
                children: [
                  for (final column in dataset.columns)
                    Chip(label: Text('${column.name}: ${column.type}')),
                ],
              ),
            ],
            if (latest?.error != null)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text(latest!.error!, style: TextStyle(color: Theme.of(context).colorScheme.error)),
              ),
            const SizedBox(height: 8),
            Row(
              children: [
                if (latest != null && !latest.isFinished) Text('Profile ${latest.status}…'),
                if (latest?.status == 'completed')
                  TextButton(
                    onPressed: () => Navigator.of(context).push(
                      MaterialPageRoute(builder: (_) => ResultScreen(api: widget.api, job: latest!)),
                    ),
                    child: const Text('View data summary'),
                  ),
                if (latest == null || latest.status == 'failed')
                  TextButton(onPressed: () => _profile(dataset), child: const Text('Run profile')),
                if (dataset.columns.isNotEmpty) ...[
                  TextButton(
                    onPressed: () => _openForm(PrepareScreen(api: widget.api, dataset: dataset)),
                    child: const Text('Prepare'),
                  ),
                  TextButton(
                    onPressed: () => _openForm(AnalyticsScreen(api: widget.api, dataset: dataset)),
                    child: const Text('Analyze'),
                  ),
                ],
              ],
            ),
          ],
        ),
      ),
    );
  }
}
