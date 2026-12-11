import 'package:fl_chart/fl_chart.dart';
import 'package:material_ui/material_ui.dart';
import 'package:web/web.dart' as web;

import '../api_client.dart';
import '../models.dart';

class ResultScreen extends StatefulWidget {
  const ResultScreen({super.key, required this.api, required this.job});

  final ApiClient api;
  final Job job;

  @override
  State<ResultScreen> createState() => _ResultScreenState();
}

class _ResultScreenState extends State<ResultScreen> {
  late final Future<JobResult> _result = widget.api.result(widget.job.id);

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: Text('${widget.job.task} — ${widget.job.datasetName}')),
      body: FutureBuilder<JobResult>(
        future: _result,
        builder: (context, snapshot) {
          if (snapshot.hasError) return Center(child: Text('${snapshot.error}'));
          final result = snapshot.data;
          if (result == null) return const Center(child: CircularProgressIndicator());
          return _content(context, result);
        },
      ),
    );
  }

  Widget _content(BuildContext context, JobResult result) {
    final titles = Theme.of(context).textTheme.titleMedium;
    return ListView(
      padding: pagePadding(context),
      children: [
        Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            for (final entry in result.summary.entries)
              _metric(context, humanizeKey(entry.key), formatValue(entry.value)),
            _metric(context, 'Workers', '${widget.job.workers}'),
            _metric(context, 'Task time', '${result.taskSeconds.toStringAsFixed(1)} s'),
          ],
        ),
        const SizedBox(height: 16),
        Wrap(
          spacing: 8,
          children: [
            for (final file in result.downloads)
              OutlinedButton.icon(
                onPressed: () => _download(file),
                icon: const Icon(Icons.download),
                label: Text('Download ${file.name.split('.').last == 'parquet' ? 'Parquet' : file.name}'),
              ),
          ],
        ),
        if (result.chart != null) ...[
          const SizedBox(height: 24),
          _chart(context, result.tables[result.chart!.table], result.chart!),
        ],
        for (final table in result.tables) ...[
          const SizedBox(height: 24),
          Text(table.title, style: titles),
          _table(table),
        ],
      ],
    );
  }

  Widget _metric(BuildContext context, String label, String value) {
    final theme = Theme.of(context);
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(label, style: theme.textTheme.labelMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant)),
            Text(value, style: theme.textTheme.titleLarge),
          ],
        ),
      ),
    );
  }

  Widget _table(ResultTable table) {
    final formats = [
      for (var c = 0; c < table.columns.length; c++) columnFormatter(table.rows, c),
    ];
    final approximate = table.columns.any((c) => c.contains('(approx)'));
    DataTable gridOf(BuildContext context) => DataTable(
      border: TableBorder.all(color: Theme.of(context).colorScheme.outlineVariant),
      columnSpacing: 16,
      horizontalMargin: 12,
      columns: [
        for (var c = 0; c < table.columns.length; c++)
          DataColumn(
            label: Text(table.columns[c].replaceAll(' (approx)', '')),
            headingRowAlignment: MainAxisAlignment.center,
          ),
      ],
      rows: [
        for (final row in table.rows)
          DataRow(cells: [
            for (var c = 0; c < row.length; c++) DataCell(Center(child: Text(formats[c](row[c])))),
          ]),
      ],
    );
    return Builder(builder: (context) {
      // On a wide screen the table is scaled down to fit; on a phone it scrolls sideways.
      final wide = MediaQuery.sizeOf(context).width >= 600;
      final grid = gridOf(context);
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          wide
              ? FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: grid)
              : SingleChildScrollView(scrollDirection: Axis.horizontal, child: grid),
          if (approximate)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(
                'Distinct count and median are approximate.',
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ),
        ],
      );
    });
  }

  Widget _chart(BuildContext context, ResultTable table, ResultChart chart) {
    final theme = Theme.of(context);
    final values = [for (final row in table.rows) (row[chart.y] as num? ?? 0).toDouble()];
    final wholeNumbers = values.every((v) => v == v.roundToDouble());
    final format = columnFormatter(table.rows, chart.y);
    final xTitle = table.columns[chart.x];
    final labels = [
      for (final row in table.rows) xTitle == 'cluster' ? 'Cluster ${row[chart.x]}' : '${row[chart.x]}',
    ];
    // With many bars, or on a phone with five or more, the labels would overlap, so they are tilted.
    final many = values.length > 8;
    final tilt = many || (MediaQuery.sizeOf(context).width < 600 && values.length > 4);
    final longest = labels.fold<int>(0, (m, l) => l.length > m ? l.length : m);
    final labelSpace = tilt ? (longest * 7 * 0.72 + 28).clamp(72, 160).toDouble() : 32.0;
    // Adjacent value labels of 8 digits would overlap, so with many bars they are abbreviated.
    String valueLabel(num v) => !many
        ? format(v)
        : v.abs() >= 1e6
            ? '${(v / 1e6).toStringAsFixed(1)}M'
            : v.abs() >= 1e3
                ? '${(v / 1e3).toStringAsFixed(1)}K'
                : format(v);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '${humanizeKey(table.columns[chart.y])} by $xTitle',
          style: theme.textTheme.titleMedium,
        ),
        const SizedBox(height: 12),
        SizedBox(
          height: 280,
          child: BarChart(
            BarChartData(
              barGroups: [
                for (var i = 0; i < values.length; i++)
                  BarChartGroupData(
                    x: i,
                    showingTooltipIndicators: const [0],
                    barRods: [
                      BarChartRodData(
                        toY: values[i],
                        width: 28,
                        color: theme.colorScheme.primary,
                        borderRadius: const BorderRadius.vertical(top: Radius.circular(4)),
                      ),
                    ],
                  ),
              ],
              gridData: const FlGridData(drawVerticalLine: false),
              borderData: FlBorderData(show: false),
              barTouchData: BarTouchData(
                handleBuiltInTouches: false,
                touchTooltipData: BarTouchTooltipData(
                  getTooltipColor: (_) => Colors.transparent,
                  tooltipPadding: EdgeInsets.zero,
                  tooltipMargin: 4,
                  getTooltipItem: (group, groupIndex, rod, rodIndex) => BarTooltipItem(
                    valueLabel(table.rows[groupIndex][chart.y] as num? ?? 0),
                    (many ? theme.textTheme.labelSmall : theme.textTheme.labelLarge) ?? const TextStyle(),
                  ),
                ),
              ),
              titlesData: FlTitlesData(
                topTitles: const AxisTitles(),
                rightTitles: const AxisTitles(),
                leftTitles: AxisTitles(
                  sideTitles: SideTitles(
                    showTitles: true,
                    reservedSize: 52,
                    getTitlesWidget: (value, meta) => wholeNumbers && value != value.roundToDouble()
                        ? const SizedBox.shrink()
                        : SideTitleWidget(meta: meta, child: Text(meta.formattedValue)),
                  ),
                ),
                bottomTitles: AxisTitles(
                  sideTitles: SideTitles(
                    showTitles: true,
                    reservedSize: labelSpace,
                    getTitlesWidget: (value, meta) => SideTitleWidget(
                      meta: meta,
                      angle: tilt ? -0.8 : 0,
                      space: tilt ? 20 : 8,
                      child: Text(labels[value.toInt()]),
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      ],
    );
  }

  void _download(Download file) {
    web.HTMLAnchorElement()
      ..href = file.url
      ..download = file.name
      ..click();
  }
}
