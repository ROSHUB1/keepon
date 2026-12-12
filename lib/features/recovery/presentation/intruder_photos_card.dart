import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/widgets/app_card.dart';
import '../../../core/widgets/confirmation_dialog.dart';
import '../../../shared/providers/providers.dart';

DateTime? _tagTime(String tag) {
  final ms = int.tryParse(tag.split('_').last);
  return ms == null ? null : DateTime.fromMillisecondsSinceEpoch(ms);
}

String _when(DateTime t) {
  String two(int v) => v.toString().padLeft(2, '0');
  return '${t.year}-${two(t.month)}-${two(t.day)} ${two(t.hour)}:${two(t.minute)}';
}

/// Photos the front camera took during an alarm (only when a face was seen). Encrypted, on this phone only.
class IntruderPhotosCard extends ConsumerStatefulWidget {
  const IntruderPhotosCard({super.key});

  @override
  ConsumerState<IntruderPhotosCard> createState() => _IntruderPhotosCardState();
}

class _IntruderPhotosCardState extends ConsumerState<IntruderPhotosCard> {
  List<String> _tags = const [];
  bool _loaded = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final tags = await ref.read(bridgeProvider).vaultList();
    if (!mounted) return;
    setState(() {
      _tags = tags;
      _loaded = true;
    });
  }

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final bridge = ref.read(bridgeProvider);
    if (!_loaded) return const SizedBox.shrink();
    if (_tags.isEmpty) {
      return AppCard(
        child: Text(
          'No photos yet. Turn on "Take a photo during an alarm" in Settings. A photo is saved only when the alarm rings and a face is seen.',
          style: text.bodySmall,
        ),
      );
    }
    return AppCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            height: 140,
            child: ListView.separated(
              scrollDirection: Axis.horizontal,
              itemCount: _tags.length,
              separatorBuilder: (_, __) => const SizedBox(width: 8),
              itemBuilder: (context, i) {
                final tag = _tags[i];
                final time = _tagTime(tag);
                return FutureBuilder<Uint8List?>(
                  future: bridge.vaultLoad(tag),
                  builder: (context, snap) {
                    final bytes = snap.data;
                    return GestureDetector(
                      onTap: bytes == null
                          ? null
                          : () => showDialog<void>(
                                context: context,
                                builder: (ctx) => Dialog(
                                  child: Column(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Image.memory(bytes),
                                      Padding(
                                        padding: const EdgeInsets.all(12),
                                        child: Text(time == null ? tag : _when(time)),
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                      child: ClipRRect(
                        borderRadius: BorderRadius.circular(10),
                        child: bytes == null
                            ? Container(width: 100, height: 140, color: Colors.black12)
                            : Image.memory(bytes, width: 100, height: 140, fit: BoxFit.cover),
                      ),
                    );
                  },
                );
              },
            ),
          ),
          const SizedBox(height: 8),
          Align(
            alignment: Alignment.centerRight,
            child: TextButton(
              onPressed: () async {
                final ok = await showConfirmation(
                  context,
                  title: 'Delete all photos?',
                  message: 'The photos are removed from this phone and cannot be restored.',
                  confirmLabel: 'Delete',
                  destructive: true,
                );
                if (!ok) return;
                await bridge.vaultPurge();
                await _load();
              },
              child: const Text('Delete all'),
            ),
          ),
        ],
      ),
    );
  }
}
