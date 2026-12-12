import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/theme/app_colors.dart';
import '../../../core/theme/app_icons.dart';
import '../../../core/theme/app_theme.dart';
import '../../../core/utilities/format.dart';
import '../../../core/utilities/snack.dart';
import '../../../core/widgets/app_card.dart';
import '../../../core/widgets/buttons.dart';
import '../../../core/widgets/glyph_icon.dart';
import '../../../shared/models/security_event.dart';
import '../../../shared/providers/protection_controller.dart';
import '../../../shared/providers/providers.dart';

/// Full-screen alarm. Back is disabled while ringing; Stop asks for the device unlock.
class AlarmScreen extends ConsumerStatefulWidget {
  const AlarmScreen({super.key});

  @override
  ConsumerState<AlarmScreen> createState() => _AlarmScreenState();
}

class _AlarmScreenState extends ConsumerState<AlarmScreen> with SingleTickerProviderStateMixin {
  bool _stopping = false;
  Uint8List? _photo;
  Timer? _photoTimer;
  late final AnimationController _pulse =
      AnimationController(vsync: this, duration: const Duration(milliseconds: 900))..repeat(reverse: true);

  @override
  void initState() {
    super.initState();
    _pollPhoto();
    _photoTimer = Timer.periodic(const Duration(seconds: 2), (_) => _pollPhoto());
  }

  @override
  void dispose() {
    _photoTimer?.cancel();
    _pulse.dispose();
    super.dispose();
  }

  /// The native alarm screen takes the photo; this picks up the newest one from the last 15 minutes.
  Future<void> _pollPhoto() async {
    if (!mounted || _photo != null) return;
    final p = ref.read(protectionProvider);
    if (!p.alarmRinging || !p.config.alarm.intruderPhoto) return;
    final bridge = ref.read(bridgeProvider);
    final tags = await bridge.vaultList();
    if (tags.isEmpty) return;
    final ms = int.tryParse(tags.first.split('_').last);
    if (ms == null) return;
    final age = DateTime.now().difference(DateTime.fromMillisecondsSinceEpoch(ms));
    if (age > const Duration(minutes: 15)) return;
    final bytes = await bridge.vaultLoad(tags.first);
    if (mounted && bytes != null) setState(() => _photo = bytes);
  }

  Future<void> _stop() async {
    setState(() => _stopping = true);
    final ok = await ref.read(protectionProvider.notifier).stopAlarm();
    if (!mounted) return;
    setState(() => _stopping = false);
    if (!ok) showKeepOnSnack(context, 'Unlock was not confirmed. The alarm keeps ringing.');
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<bool>(protectionProvider.select((p) => p.alarmRinging), (prev, next) {
      if (prev == true && !next && mounted) context.go('/home');
      if (prev != true && next) _pollPhoto();
    });

    final t = KeepOnTokens.of(context);
    final text = Theme.of(context).textTheme;
    final ringing = ref.watch(protectionProvider.select((p) => p.alarmRinging));
    final requireAuth = ref.watch(settingsProvider.select((s) => s.requireAuth));
    final events = ref.watch(eventsProvider);
    SecurityEvent? cause;
    for (final e in events) {
      if (e.alarmTriggered) {
        cause = e;
        break;
      }
    }

    return PopScope(
      canPop: !ringing,
      child: Scaffold(
        backgroundColor: ringing ? AppColors.error.withValues(alpha: t.isDark ? 0.22 : 0.10) : t.background,
        body: SafeArea(
          child: Padding(
            padding: const EdgeInsets.all(AppSpace.xl),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                const Spacer(),
                if (_photo != null)
                  ClipRRect(
                    borderRadius: BorderRadius.circular(16),
                    child: Stack(
                      alignment: Alignment.bottomCenter,
                      children: [
                        Image.memory(_photo!, width: double.infinity, height: 300, fit: BoxFit.cover),
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.all(14),
                          color: Colors.black.withValues(alpha: 0.62),
                          child: Text(
                            ref.read(protectionProvider).config.alarm.trackLocation
                                ? 'This phone is protected.\nYour photo and location are being recorded.'
                                : 'This phone is protected.\nYour photo has been recorded.',
                            textAlign: TextAlign.center,
                            style: const TextStyle(color: Colors.white, fontWeight: FontWeight.w700, fontSize: 17),
                          ),
                        ),
                      ],
                    ),
                  )
                else
                Center(
                  child: AnimatedBuilder(
                    animation: _pulse,
                    builder: (context, _) {
                      final v = ringing ? _pulse.value : 0.0;
                      return Container(
                        width: 150 + 28 * v,
                        height: 150 + 28 * v,
                        alignment: Alignment.center,
                        decoration: BoxDecoration(
                          shape: BoxShape.circle,
                          color: AppColors.error.withValues(alpha: ringing ? 0.10 + 0.12 * v : 0.06),
                        ),
                        child: GlyphIcon(AppIcons.alert, size: 72),
                      );
                    },
                  ),
                ),
                const SizedBox(height: 20),
                Text(
                  ringing ? 'Alarm is ringing' : 'No alarm is ringing',
                  style: text.headlineMedium,
                  textAlign: TextAlign.center,
                ),
                const SizedBox(height: 8),
                Text(
                  ringing
                      ? (cause?.description ?? 'KEEPON detected something.')
                      : 'The alarm has stopped.',
                  style: text.bodyLarge,
                  textAlign: TextAlign.center,
                ),
                if (ringing && cause != null) ...[
                  const SizedBox(height: 4),
                  Text(
                    '${formatTime(cause.timestamp)} · ${cause.type.title}',
                    style: text.bodySmall,
                    textAlign: TextAlign.center,
                  ),
                ],
                const Spacer(),
                if (ringing) ...[
                  Text(
                    'Location is being recorded on this phone while the session is active.',
                    style: text.bodySmall,
                    textAlign: TextAlign.center,
                  ),
                  const SizedBox(height: 12),
                  PrimaryButton(
                    label: 'Stop alarm',
                    danger: true,
                    loading: _stopping,
                    onPressed: _stop,
                  ),
                  const SizedBox(height: 10),
                  Text(
                    requireAuth
                        ? 'You will be asked for your PIN, pattern or fingerprint.'
                        : 'Unlock confirmation is turned off in Settings.',
                    style: text.bodySmall,
                    textAlign: TextAlign.center,
                  ),
                ] else
                  PrimaryButton(label: 'Back to KEEPON', onPressed: () => context.go('/home')),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
