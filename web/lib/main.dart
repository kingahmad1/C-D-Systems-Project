import 'package:material_ui/material_ui.dart';

import 'api_client.dart';
import 'screens/datasets.dart';
import 'screens/jobs.dart';
import 'screens/passcode.dart';

void main() {
  runApp(const DataServiceApp());
}

class DataServiceApp extends StatelessWidget {
  const DataServiceApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Data Processing Service',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(colorSchemeSeed: Colors.indigo),
      home: const PasscodeScreen(),
    );
  }
}

class HomeScreen extends StatelessWidget {
  const HomeScreen({super.key, required this.api});

  final ApiClient api;

  @override
  Widget build(BuildContext context) {
    return DefaultTabController(
      length: 2,
      child: Scaffold(
        appBar: AppBar(
          title: const Text('Data Processing Service'),
          bottom: const TabBar(
            tabs: [Tab(text: 'Datasets'), Tab(text: 'Jobs')],
          ),
        ),
        body: TabBarView(
          children: [DatasetsScreen(api: api), JobsScreen(api: api)],
        ),
      ),
    );
  }
}
