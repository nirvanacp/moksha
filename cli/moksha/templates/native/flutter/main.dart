import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:moksha/moksha.dart' as sdk;

void main() => runApp(const MaterialApp(home: Reader()));

class Reader extends StatefulWidget {
  const Reader({super.key});
  @override
  State<Reader> createState() => _ReaderState();
}

class _ReaderState extends State<Reader> {
  sdk.MokshaSession? session;
  sdk.FeedSubscription<String>? feed;
  late final StreamSubscription<bool> attachments;
  String status = 'Opening page…';
  bool busy = false;
  int generation = 0;
  bool opening = false;
  @override
  void initState() {
    super.initState();
    attachments = sdk.MokshaSession.attachments.listen((attached) {
      if (!mounted) return;
      if (attached) {
        open();
      } else {
        generation++;
        opening = false;
        setState(() {
          session = null;
          feed = null;
          status = 'Reconnecting…';
        });
      }
    });
    open();
  }

  Future<void> open() async {
    if (opening || session != null) return;
    opening = true;
    final token = ++generation;
    try {
      final client = await sdk.MokshaSession.open();
      if (!mounted || token != generation) {
        await client.close();
        return;
      }
      client.events.listen((event) {
        if (event is sdk.LifecycleChanged &&
            event.lifecycle.state == 'closed' &&
            mounted &&
            token == generation &&
            session == client) {
          setState(() {
            session = null;
            feed = null;
            busy = false;
            status = 'Session closed';
          });
        }
      });
      setState(() {
        session = client;
        feed = client.observe(
          const sdk.Query(
            context: 'main',
            feed: 'entries',
            arguments: {},
            ownerScope: 'memory',
            projection: ['title'],
            cache: 'memory',
          ),
          const sdk.Bounds(start: 0, end: 32),
          (raw) => (raw as Map)['title'] as String,
        );
        status = 'Ready';
      });
    } catch (_) {
      if (mounted && token == generation)
        setState(() => status = 'Could not open this reader');
    } finally {
      if (token == generation) opening = false;
    }
  }

  Future<void> retry() async {
    final old = session;
    setState(() {
      session = null;
      feed = null;
      status = 'Reconnecting…';
    });
    await old?.close();
    if (mounted) await open();
  }

  Future<void> toggle() async {
    final client = session;
    if (client == null || busy) return;
    setState(() => busy = true);
    try {
      if (!await client.verifyAccount('main'))
        throw StateError('Account unavailable');
      final id = DateTime.now().microsecondsSinceEpoch.toString();
      final key = sdk.Submission(
        context: 'main',
        command: 'select',
        target: 'page',
        submissionId: id,
        attemptId: id,
        beforeRevision: await client.actionRevision('main', 'select', 'page'),
      );
      final receipt = await client.perform(key, {}).outcome;
      if (receipt?.status == 'confirmed') await client.markReviewed(key);
      if (mounted && session == client)
        setState(() => status = 'Bookmark: ${receipt?.status ?? "unknown"}');
    } catch (_) {
      if (mounted && session == client)
        setState(() => status = 'Check the page before retrying');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  void dispose() {
    unawaited(attachments.cancel());
    unawaited(session?.close());
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final current = feed;
    return Scaffold(
      appBar: AppBar(title: const Text('Reading room')),
      body: SafeArea(
        child: Column(
          children: [
            Text(status),
            if (session == null && !opening)
              TextButton(onPressed: open, child: const Text('Reconnect')),
            if (current != null)
              Expanded(
                child: StreamBuilder<sdk.Rows<String>>(
                  stream: current.stream,
                  builder: (context, snapshot) {
                    if (snapshot.hasError)
                      return Center(
                        child: TextButton(
                          onPressed: retry,
                          child: const Text('Could not load entries. Retry'),
                        ),
                      );
                    final rows = snapshot.data?.items;
                    if (rows == null)
                      return const Center(child: CircularProgressIndicator());
                    return ListView.builder(
                      itemCount: rows.length,
                      itemBuilder: (context, index) {
                        final row = rows[index];
                        return ListTile(
                          key: ValueKey(row.id),
                          title: Text(row.value),
                        );
                      },
                    );
                  },
                ),
              ),
            FilledButton(
              onPressed: session == null || busy ? null : toggle,
              child: const Text('Toggle bookmark'),
            ),
            TextButton(
              onPressed:
                  session == null ? null : () => session!.showWebsite('main'),
              child: const Text('View website'),
            ),
            TextButton(
              onPressed: () => const MethodChannel('applet/settings').invokeMethod<void>('accessibility'),
              child: const Text('Accessibility settings'),
            ),
          ],
        ),
      ),
    );
  }
}
