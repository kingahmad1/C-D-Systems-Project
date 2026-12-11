import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../api_client.dart';
import '../models.dart';
import 'result.dart';

class JobsScreen extends StatefulWidget {
  const JobsScreen({super.key, required this.api});

  final ApiClient api;

  @override
  State<JobsScreen> createState() => _JobsScreenState();
}

class _JobsScreenState extends State<JobsScreen> {
  List<Job>? _jobs;
  Timer? _timer;
  String? _error;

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
      final jobs = await widget.api.jobs();
      if (!mounted) return;
      setState(() {
        _jobs = jobs;
        _error = null;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() => _error = '$e');
    }
    _timer?.cancel();
    if (_jobs?.any((job) => !job.isFinished) ?? false) {
      _timer = Timer(const Duration(seconds: 5), _load);
    }
  }

  @override
  Widget build(BuildContext context) {
    final jobs = _jobs;
    return ListView(
      padding: pagePadding(context),
      children: [
        Align(
          alignment: Alignment.centerRight,
          child: IconButton(onPressed: _load, icon: const Icon(Icons.refresh), tooltip: 'Refresh'),
        ),
        if (_error != null) Text(_error!, style: TextStyle(color: Theme.of(context).colorScheme.error)),
        if (jobs == null && _error == null) const LinearProgressIndicator(),
        if (jobs != null && jobs.isEmpty) const Text('No jobs yet.'),
        for (final job in jobs ?? <Job>[]) _tile(job),
      ],
    );
  }

  Widget _tile(Job job) {
    final color = switch (job.status) {
      'completed' => Colors.green,
      'failed' => Colors.red,
      'running' => Colors.blue,
      _ => Colors.grey,
    };
    final created = job.createdAt.toLocal();
    final times = [
      'Submitted ${_clock(job.createdAt, created)}',
      if (job.startedAt != null) 'Started ${_clock(job.startedAt!, created)}',
      if (job.completedAt != null) 'Completed ${_clock(job.completedAt!, created)}',
    ].join(' · ');
    final summary = [
      '${job.workers} workers',
      if (job.durationSeconds != null) '${job.durationSeconds} s',
    ].join(' · ');
    return Card(
      child: ListTile(
        title: Row(
          children: [
            Flexible(child: Text('${job.task} — ${job.datasetName}')),
            const SizedBox(width: 8),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
              decoration: BoxDecoration(
                color: color.withValues(alpha: 0.15),
                borderRadius: BorderRadius.circular(12),
              ),
              child: Text(job.status, style: TextStyle(color: color, fontSize: 12, fontWeight: FontWeight.w600)),
            ),
          ],
        ),
        subtitle: Text(
          '${_date(created)}  ·  $times\n$summary${job.error == null ? '' : '\n${job.error}'}',
        ),
        trailing: job.status == 'completed' ? const Icon(Icons.chevron_right) : null,
        onTap: job.status == 'completed'
            ? () => Navigator.of(context).push(
                MaterialPageRoute(builder: (_) => ResultScreen(api: widget.api, job: job)),
              )
            : null,
      ),
    );
  }

  String _date(DateTime time) => time.toString().substring(0, 10);

  /// Time of day; the date is added only when it differs from the submit date.
  String _clock(DateTime time, DateTime created) {
    final local = time.toLocal().toString().substring(0, 19);
    return _date(time.toLocal()) == _date(created) ? local.substring(11) : local;
  }
}
