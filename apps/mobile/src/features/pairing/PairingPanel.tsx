import { useState } from 'react';
import {
  ActivityIndicator,
  Image,
  Pressable,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from 'react-native';
import type { ShutterStatus } from '../../native/NativeShutterTest';
import {
  ActionButton,
  CardText,
  FeatureCard,
  Icon,
  colors,
} from '../../ui/controls';
import type { ShutterAction } from '../shutter-test/useShutterTest';

const progress: Record<string, string> = {
  starting: 'Starting local session…',
  opening: 'Opening Samsung Camera…',
};

const outcomes: Record<string, string> = {
  ended: 'Session ended.',
  networkUnavailable:
    'Turn on this phone’s hotspot or join Wi-Fi, then try again.',
  hostUnavailable: 'Could not start the local session. Try again.',
  disconnected: 'Connection lost. Check Wi-Fi and try again.',
  cameraClosed: 'Samsung Camera closed or the phone locked.',
  cameraUnavailable: 'Could not open Samsung Camera.',
};

export function isPairingActive(state?: string) {
  return ['starting', 'waiting', 'approval', 'opening', 'ready'].includes(
    state ?? '',
  );
}

export function PairingPanel({
  status,
  error,
  run,
}: {
  status: ShutterStatus;
  error: string | null;
  run: (action: ShutterAction) => Promise<void>;
}) {
  const { height, width } = useWindowDimensions();
  const [showCode, setShowCode] = useState(false);
  const state = status.pairingState ?? 'idle';
  const landscape = width > height && height < 500;
  const qrSize = landscape
    ? Math.min(148, Math.max(92, height - 190))
    : Math.min(232, Math.max(120, height - 320));

  if (state === 'waiting') {
    const showQr = Boolean(status.pairingQr) && !showCode;
    return (
      <View style={styles.center}>
        <FeatureCard title="Pair another phone">
          <View
            style={[styles.invite, landscape && showQr && styles.inviteRow]}
          >
            {showQr && (
              <Image
                source={{ uri: status.pairingQr }}
                accessibilityLabel="Pairing QR code"
                style={[styles.qr, { width: qrSize }]}
              />
            )}
            <View
              style={[
                styles.inviteDetails,
                landscape && showQr && styles.rowDetails,
              ]}
            >
              {showQr ? (
                <CardText>
                  Join the same Wi-Fi or hotspot on your other phone, then scan.
                </CardText>
              ) : (
                <>
                  <CardText>
                    Open the address on your other phone and enter this code.
                  </CardText>
                  <Text selectable style={styles.code}>
                    {status.pairingCode}
                  </Text>
                  <Text selectable style={styles.address}>
                    {status.pairingAddress}
                  </Text>
                </>
              )}
              {Boolean(status.pairingQr) && (
                <Pressable
                  accessibilityRole="button"
                  style={styles.link}
                  onPress={() => setShowCode(value => !value)}
                >
                  <Text style={styles.linkText}>
                    {showQr ? 'Use pairing code' : 'Show QR code'}
                  </Text>
                </Pressable>
              )}
            </View>
          </View>
          {error && <CardText live>{error}</CardText>}
        </FeatureCard>
      </View>
    );
  }

  if (state === 'approval') {
    const requesting = status.previewStatus === 'permission';
    const notice =
      status.previewStatus === 'denied'
        ? 'Preview permission was declined.'
        : status.previewStatus === 'unavailable'
        ? 'Preview couldn’t start.'
        : 'For live preview, select Samsung Camera in Android’s sharing prompt.';
    return (
      <View style={styles.center}>
        <FeatureCard title="Approve connection">
          <CardText live>{error || notice}</CardText>
          <ActionButton
            icon="phone"
            label="Share preview"
            disabled={requesting}
            onPress={() => run('approvePairingWithPreview')}
          />
          <ActionButton
            icon="camera"
            label="Shutter only"
            secondary
            disabled={requesting}
            onPress={() => run('approvePairing')}
          />
        </FeatureCard>
      </View>
    );
  }

  if (progress[state] || (state === 'idle' && !error)) {
    return (
      <View style={[styles.center, styles.status]}>
        <ActivityIndicator color={colors.brand} />
        <CardText live>
          {error || progress[state] || 'Starting session…'}
        </CardText>
      </View>
    );
  }

  return (
    <View style={styles.center}>
      {state === 'ready' ? (
        <FeatureCard title="Session ready">
          <Icon name="camera" />
          <CardText live>
            {error || 'Keep Samsung Camera open on this phone.'}
          </CardText>
        </FeatureCard>
      ) : (
        <FeatureCard title="Remote Shutter">
          <CardText live>
            {error || outcomes[state] || 'Could not start the session.'}
          </CardText>
          <ActionButton
            icon="phone"
            label="Try again"
            onPress={() => {
              setShowCode(false);
              run('startPairing');
            }}
          />
        </FeatureCard>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  center: { flex: 1, justifyContent: 'center' },
  status: { alignItems: 'center', gap: 10 },
  invite: { alignItems: 'center', gap: 6 },
  inviteRow: { flexDirection: 'row', gap: 16 },
  inviteDetails: { gap: 4, alignItems: 'center' },
  rowDetails: { flex: 1 },
  qr: {
    maxWidth: '100%',
    aspectRatio: 1,
    alignSelf: 'center',
    backgroundColor: colors.surface,
  },
  code: {
    color: colors.ink,
    textAlign: 'center',
    fontWeight: '700',
    fontSize: 32,
    letterSpacing: 5,
    fontVariant: ['tabular-nums'],
  },
  address: { color: colors.muted, textAlign: 'center', fontSize: 14 },
  link: {
    minHeight: 48,
    alignSelf: 'center',
    justifyContent: 'center',
    paddingHorizontal: 12,
  },
  linkText: { color: colors.action, fontWeight: '600', fontSize: 15 },
});
