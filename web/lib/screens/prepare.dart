import 'package:material_ui/material_ui.dart';

import '../api_client.dart';
import '../models.dart';

/// Lets the user choose how many Spark workers run a job.
class WorkersField extends StatelessWidget {
  const WorkersField({super.key, required this.value, required this.onChanged});

  final int value;
  final ValueChanged<int> onChanged;

  @override
  Widget build(BuildContext context) {
    return DropdownButtonFormField<int>(
      initialValue: value,
      decoration: const InputDecoration(
        labelText: 'Spark workers',
        helperText: 'More workers can speed up large datasets; small ones may not benefit.',
      ),
      items: [
        for (final count in [1, 2, 4, 8]) DropdownMenuItem(value: count, child: Text('$count')),
      ],
      onChanged: (count) => onChanged(count!),
    );
  }
}

/// Tells the user what is still missing before a job can run, or how long it takes.
class RunHint extends StatelessWidget {
  const RunHint({super.key, this.missing});

  final String? missing;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: Text(
        missing ?? 'A job usually takes 1–2 minutes. Track it in the Jobs tab.',
        style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
      ),
    );
  }
}

class PrepareScreen extends StatefulWidget {
  const PrepareScreen({super.key, required this.api, required this.dataset});

  final ApiClient api;
  final Dataset dataset;

  @override
  State<PrepareScreen> createState() => _PrepareScreenState();
}

class _PrepareScreenState extends State<PrepareScreen> {
  static const _labels = {
    'dropDuplicates': 'Remove duplicate rows',
    'dropNulls': 'Remove rows with missing values',
    'fillNulls': 'Fill missing values',
    'filter': 'Keep rows that match a condition',
    'rename': 'Rename a column',
  };

  final List<Map<String, dynamic>> _operations = [];
  final _value = TextEditingController();
  String _op = 'dropDuplicates';
  String? _column;
  String _fill = 'mean';
  String _operator = '>';
  int _workers = 2;
  bool _submitting = false;

  @override
  void dispose() {
    _value.dispose();
    super.dispose();
  }

  /// Column names as they will be after the renames already in the list.
  List<String> get _columns {
    final names = [for (final column in widget.dataset.columns) column.name];
    for (final operation in _operations) {
      if (operation['op'] == 'rename') {
        names[names.indexOf(operation['from'] as String)] = operation['to'] as String;
      }
    }
    return names;
  }

  void _add() {
    final text = _value.text.trim();
    final needsColumn = _op == 'fillNulls' || _op == 'filter' || _op == 'rename';
    final needsText = _op == 'filter' || _op == 'rename' || (_op == 'fillNulls' && _fill == 'value');
    if (needsColumn && _column == null) return _showMessage('Choose a column');
    if (needsText && text.isEmpty) return _showMessage('Enter a value');
    if (_op == 'rename' && _columns.contains(text)) return _showMessage('That name is already used');

    final operation = <String, dynamic>{'op': _op};
    switch (_op) {
      case 'dropNulls':
        operation['columns'] = [?_column];
      case 'fillNulls':
        operation['column'] = _column;
        operation['value'] = _fill == 'value' ? text : _fill;
      case 'filter':
        operation['column'] = _column;
        operation['operator'] = _operator;
        operation['value'] = text;
      case 'rename':
        operation['from'] = _column;
        operation['to'] = text;
    }
    setState(() {
      _operations.add(operation);
      _column = null;
      _value.clear();
    });
  }

  String _describe(Map<String, dynamic> operation) {
    final label = _labels[operation['op']]!;
    return switch (operation['op']) {
      'dropNulls' =>
        '$label: ${(operation['columns'] as List).isEmpty ? 'any column' : (operation['columns'] as List).join(', ')}',
      'fillNulls' => '$label: ${operation['column']} = ${operation['value']}',
      'filter' => '$label: ${operation['column']} ${operation['operator']} ${operation['value']}',
      'rename' => '$label: ${operation['from']} → ${operation['to']}',
      _ => label,
    };
  }

  Future<void> _submit() async {
    setState(() => _submitting = true);
    try {
      await widget.api.createJob(
        widget.dataset.id,
        'prepare',
        params: {'operations': _operations},
        workers: _workers,
      );
      if (mounted) Navigator.of(context).pop(true);
    } catch (e) {
      if (!mounted) return;
      setState(() => _submitting = false);
      _showMessage('$e');
    }
  }

  void _showMessage(String message) {
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  @override
  Widget build(BuildContext context) {
    // A new key makes the dropdowns forget their old choice.
    final reset = '$_op-${_operations.length}';
    final needsText = _op == 'filter' || _op == 'rename' || (_op == 'fillNulls' && _fill == 'value');
    return Scaffold(
      appBar: AppBar(title: Text('Prepare — ${widget.dataset.name}')),
      body: ListView(
        padding: pagePadding(context),
        children: [
          DropdownButtonFormField<String>(
            initialValue: _op,
            decoration: const InputDecoration(labelText: 'Operation'),
            items: [
              for (final entry in _labels.entries)
                DropdownMenuItem(value: entry.key, child: Text(entry.value)),
            ],
            onChanged: (op) => setState(() {
              _op = op!;
              _column = null;
              _value.clear();
            }),
          ),
          if (_op != 'dropDuplicates')
            DropdownButtonFormField<String>(
              key: ValueKey('column-$reset'),
              initialValue: _column,
              decoration: InputDecoration(
                labelText: _op == 'dropNulls' ? 'Column (leave empty for any column)' : 'Column',
              ),
              items: [for (final name in _columns) DropdownMenuItem(value: name, child: Text(name))],
              onChanged: (name) => setState(() => _column = name),
            ),
          if (_op == 'fillNulls')
            DropdownButtonFormField<String>(
              initialValue: _fill,
              decoration: const InputDecoration(labelText: 'Fill with'),
              items: const [
                DropdownMenuItem(value: 'mean', child: Text('Mean')),
                DropdownMenuItem(value: 'median', child: Text('Median')),
                DropdownMenuItem(value: 'value', child: Text('A fixed value')),
              ],
              onChanged: (fill) => setState(() => _fill = fill!),
            ),
          if (_op == 'filter')
            DropdownButtonFormField<String>(
              initialValue: _operator,
              decoration: const InputDecoration(labelText: 'Condition'),
              items: [
                for (final operator in ['>', '>=', '<', '<=', '==', '!='])
                  DropdownMenuItem(value: operator, child: Text(operator)),
              ],
              onChanged: (operator) => setState(() => _operator = operator!),
            ),
          if (needsText)
            TextField(
              controller: _value,
              decoration: InputDecoration(labelText: _op == 'rename' ? 'New name' : 'Value'),
            ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton.icon(
              onPressed: _add,
              icon: const Icon(Icons.add),
              label: const Text('Add operation'),
            ),
          ),
          const SizedBox(height: 16),
          if (_operations.isEmpty) const Text('No operations added yet.'),
          for (var i = 0; i < _operations.length; i++)
            ListTile(
              leading: Text('${i + 1}'),
              title: Text(_describe(_operations[i])),
              // Only the last one can be removed, because later steps may depend on earlier ones.
              trailing: i == _operations.length - 1
                  ? IconButton(
                      icon: const Icon(Icons.delete_outline),
                      tooltip: 'Remove',
                      onPressed: () => setState(() {
                        _operations.removeLast();
                        _column = null;
                      }),
                    )
                  : null,
            ),
          const SizedBox(height: 16),
          WorkersField(value: _workers, onChanged: (count) => setState(() => _workers = count)),
          const SizedBox(height: 16),
          FilledButton(
            onPressed: _operations.isEmpty || _submitting ? null : _submit,
            child: Text(_submitting ? 'Submitting…' : 'Run preparation job'),
          ),
          RunHint(missing: _operations.isEmpty ? 'Add at least one operation first.' : null),
        ],
      ),
    );
  }
}
