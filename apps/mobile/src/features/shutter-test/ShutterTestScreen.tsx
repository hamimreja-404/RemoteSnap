import { useEffect, useState } from 'react';
import {
  BackHandler,
  Image,
  Pressable,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useShutterTest } from './useShutterTest';
import { PairingPanel, isPairingActive } from '../pairing/PairingPanel';
import {
  ActionButton,
  CardText,
  FeatureCard,
  Icon,
  colors,
} from '../../ui/controls';

const resultMessages: Record<string, string> = {
  WAITING: 'Keep Samsung Camera open.',
  PRESSING: 'Pressing the shutter…',
  SHUTTER_PRESSED: 'Shutter pressed. Check Gallery for a new photo.',
  SHUTTER_TAPPED: 'Shutter tapped. Check Gallery for a new photo.',
  PHONE_LOCKED: 'Unlock this phone and try again.',
  CAMERA_NOT_ACTIVE: 'Keep Samsung Camera open during the test.',
  CAMERA_UNAVAILABLE: 'Could not open Samsung Camera.',
  SHUTTER_NOT_FOUND: 'Select Photo mode and try again.',
  ACTION_REJECTED: 'Android rejected the shutter tap. Try again.',
  ACTION_UNCONFIRMED: 'Could not confirm the shutter tap. Check Gallery.',
  SERVICE_DISCONNECTED: 'Enable shutter access and try again.',
  CANCELLED: 'Test cancelled.',
};

type Screen = 'home' | 'remote' | 'test';

export function ShutterTestScreen() {
  const { status, error, run, supported } = useShutterTest();
  const { height } = useWindowDimensions();
  const [screen, setScreen] = useState<Screen>('home');
  const available = supported && status?.available !== false;
  const ready = status?.service === 'ready';
  const waiting = status?.result === 'WAITING';
  const pressing = status?.result === 'PRESSING';
  const active = isPairingActive(status?.pairingState);
  const page = active ? 'remote' : screen;
  const compact = height < 600;

  async function back() {
    if (page === 'remote' && active) {
      await run('endPairing');
    } else if (page === 'test' && waiting) {
      await run('cancelTest');
    }
    setScreen('home');
  }

  useEffect(() => {
    const subscription = BackHandler.addEventListener(
      'hardwareBackPress',
      () => {
        if (page === 'home') return false;
        back();
        return true;
      },
    );
    return () => subscription.remove();
  });

  function startSession() {
    setScreen('remote');
    run('startPairing');
  }

  return (
    <SafeAreaView style={styles.screen}>
      <View style={[styles.content, compact && styles.compact]}>
        <View style={styles.header}>
          <View style={styles.headerSide}>
            {page !== 'home' && (
              <Pressable
                accessibilityRole="button"
                onPress={back}
                style={styles.back}
              >
                <Icon name="back" />
                <Text style={styles.backLabel}>Back</Text>
              </Pressable>
            )}
          </View>
          <View style={styles.brand}>
            <Image
              accessible={false}
              source={{ uri: 'remotesnap_mark' }}
              style={styles.logo}
              resizeMode="contain"
            />
            <Text accessibilityRole="header" style={styles.brandName}>
              RemoteSnap
            </Text>
          </View>
          <View style={styles.headerSide} />
        </View>

        {page === 'home' && (
          <View style={styles.cards}>
            <FeatureCard title="Remote Shutter">
              <CardText live>
                {error ||
                  (!available
                    ? 'Available on supported Samsung phones.'
                    : status?.service === 'disabled'
                    ? 'Enable RemoteSnap shutter in Accessibility settings.'
                    : ready
                    ? 'Pair another phone to take photos.'
                    : 'Checking shutter access…')}
              </CardText>
              {available && status?.service === 'disabled' && (
                <ActionButton
                  label="Open Accessibility settings"
                  onPress={() => run('openAccessibilitySettings')}
                />
              )}
              {available && ready && (
                <ActionButton
                  icon="phone"
                  label="Start session"
                  disabled={waiting || pressing || active}
                  onPress={startSession}
                />
              )}
            </FeatureCard>
            {available && ready && (
              <FeatureCard title="Local shutter test">
                <ActionButton
                  icon="camera"
                  label="Open shutter test"
                  secondary
                  onPress={() => setScreen('test')}
                />
              </FeatureCard>
            )}
          </View>
        )}

        {page === 'remote' && status && (
          <PairingPanel status={status} error={error} run={run} />
        )}

        {page === 'test' && (
          <View style={styles.cards}>
            <FeatureCard title="Local shutter test">
              <CardText live>
                {error ||
                  (status && resultMessages[status.result]) ||
                  'Opens Samsung Camera and tests the shutter.'}
              </CardText>
              <ActionButton
                icon="camera"
                label={waiting ? 'Cancel test' : 'Run shutter test'}
                disabled={!ready || pressing}
                onPress={() => run(waiting ? 'cancelTest' : 'startTest')}
              />
            </FeatureCard>
          </View>
        )}
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: colors.canvas },
  content: {
    flex: 1,
    paddingHorizontal: 16,
    paddingTop: 8,
    paddingBottom: 12,
    width: '100%',
    maxWidth: 480,
    alignSelf: 'center',
    gap: 12,
  },
  compact: { gap: 6, paddingTop: 0, paddingBottom: 6 },
  header: {
    minHeight: 50,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  headerSide: { flex: 1 },
  brand: {
    flexDirection: 'row',
    justifyContent: 'center',
    alignItems: 'center',
  },
  logo: { width: 48, height: 48, marginRight: 1 },
  brandName: {
    color: colors.ink,
    fontSize: 21,
    fontWeight: '700',
    letterSpacing: -0.4,
  },
  back: {
    flexDirection: 'row',
    gap: 1,
    minHeight: 48,
    alignItems: 'center',
    alignSelf: 'flex-start',
  },
  backLabel: {
    color: colors.action,
    fontSize: 14,
    fontWeight: '600',
    flexShrink: 1,
  },
  cards: { gap: 12 },
});
