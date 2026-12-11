import 'package:material_ui/material_ui.dart';

import '../api_client.dart';
import '../models.dart';
import 'prepare.dart';

class AnalyticsScreen extends StatefulWidget {
  const AnalyticsScreen({super.key, required this.api, required this.dataset});

  final ApiClient api;
  final Dataset dataset;

  @override
  State<AnalyticsScreen> createState() => _AnalyticsScreenState();
}

class _AnalyticsScreenState extends State<AnalyticsScreen> {
  static const _tasks = {
    'regression': 'Linear regression (supervised)',
    'kmeans': 'K-Means clustering (unsupervised)',
    'timeagg': 'Time-based aggregation',
    'correlation': 'Correlation between columns',
  };

  final Set<String> _selected = {};
  String _task = 'regression';
  String? _target;
  String? _timeColumn;
  String _valueColumn = '';
  String _unit = 'month';
  int _k = 3;
  int _workers = 2;
  bool _submitting = false;

  List<String> get _numericColumns {
    final numeric = RegExp(r'^(tinyint|smallint|int|bigint|float|double|decimal)');
    return [
      for (final column in widget.dataset.columns)
        if (numeric.hasMatch(column.type)) column.name,
    ];
  }

  /// Text columns are included because Spark can often read dates from them.
  List<String> get _timeColumns => [
    for (final column in widget.dataset.columns)
      if (column.type.startsWith('timestamp') || column.type == 'date' || column.type == 'string')
        column.name,
  ];

  /// The chosen columns in dataset order, without the regression target.
  List<String> get _features => [
    for (final name in _numericColumns)
      if (_selected.contains(name) && !(_task == 'regression' && name == _target)) name,
  ];

  Map<String, dynamic>? _params() {
    switch (_task) {
      case 'regression':
        if (_target == null || _features.isEmpty) return null;
        return {'target': _target, 'features': _features};
      case 'kmeans':
        if (_features.isEmpty) return null;
        return {'features': _features, 'k': _k};
      case 'timeagg':
        if (_timeColumn == null) return null;
        return {'timeColumn': _timeColumn, 'unit': _unit, 'valueColumn': _valueColumn};
      default:
        if (_features.length < 2) return null;
        return {'columns': _features};
    }
  }

  /// What the user still has to choose; only called while the parameters are incomplete.
  String _missing() {
    switch (_task) {
      case 'regression':
        return _target == null ? 'Choose a target column first.' : 'Select at least one feature column.';
      case 'kmeans':
        return 'Select at least one feature column.';
      case 'timeagg':
        return 'Choose a date or time column first.';
      default:
        return 'Select at least two columns.';
    }
  }

  Future<void> _submit(Map<String, dynamic> params) async {
    setState(() => _submitting = true);
    try {
      await widget.api.createJob(widget.dataset.id, _task, params: params, workers: _workers);
      if (mounted) Navigator.of(context).pop(true);
    } catch (e) {
      if (!mounted) return;
      setState(() => _submitting = false);
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('$e')));
    }
  }

  Widget _dropdown<T>(String label, T? value, Map<T, String> options, ValueChanged<T> onChanged) {
    return DropdownButtonFormField<T>(
      key: ValueKey('$_task-$label'),
      initialValue: value,
      decoration: InputDecoration(labelText: label),
      items: [
        for (final entry in options.entries)
          DropdownMenuItem(value: entry.key, child: Text(entry.value)),
      ],
      onChanged: (chosen) => setState(() => onChanged(chosen as T)),
    );
  }

  Widget _columnChips(String label) {
    return Padding(
      padding: const EdgeInsets.only(top: 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('$label — tap to select'),
          const SizedBox(height: 6),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              for (final name in _numericColumns)
                if (!(_task == 'regression' && name == _target))
                  FilterChip(
                    label: Text(name),
                    selected: _selected.contains(name),
                    onSelected: (on) =>
                        setState(() => on ? _selected.add(name) : _selected.remove(name)),
                  ),
            ],
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final params = _params();
    final numeric = {for (final name in _numericColumns) name: name};
    return Scaffold(
      appBar: AppBar(title: Text('Analyze — ${widget.dataset.name}')),
      body: ListView(
        padding: pagePadding(context),
        children: [
          DropdownButtonFormField<String>(
            initialValue: _task,
            decoration: const InputDecoration(labelText: 'Task'),
            items: [
              for (final entry in _tasks.entries)
                DropdownMenuItem(value: entry.key, child: Text(entry.value)),
            ],
            onChanged: (task) => setState(() {
              _task = task!;
              _selected.clear();
            }),
          ),
          if (_task == 'regression') ...[
            _dropdown<String>('Target column', _target, numeric, (name) => _target = name),
            _columnChips('Feature columns'),
          ],
          if (_task == 'kmeans') ...[
            _columnChips('Feature columns'),
            _dropdown<int>(
              'Number of clusters',
              _k,
              {for (var k = 2; k <= 10; k++) k: '$k'},
              (k) => _k = k,
            ),
          ],
          if (_task == 'timeagg') ...[
            _dropdown<String>(
              'Date or time column',
              _timeColumn,
              {for (final name in _timeColumns) name: name},
              (name) => _timeColumn = name,
            ),
            _dropdown<String>(
              'Group by',
              _unit,
              const {'hour': 'Hour of day', 'dayOfWeek': 'Day of week', 'month': 'Month'},
              (unit) => _unit = unit,
            ),
            _dropdown<String>(
              'Value to total (optional)',
              _valueColumn,
              {'': 'Count rows only', ...numeric},
              (name) => _valueColumn = name,
            ),
          ],
          if (_task == 'correlation') _columnChips('Columns (at least two)'),
          const SizedBox(height: 16),
          WorkersField(value: _workers, onChanged: (count) => setState(() => _workers = count)),
          const SizedBox(height: 16),
          FilledButton(
            onPressed: params == null || _submitting ? null : () => _submit(params),
            child: Text(_submitting ? 'Submitting…' : 'Run job'),
          ),
          RunHint(missing: params == null ? _missing() : null),
        ],
      ),
    );
  }
}
