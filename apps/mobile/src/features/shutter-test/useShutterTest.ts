import { useEffect, useState } from 'react';
import { AppState } from 'react-native';
import NativeShutterTest from '../../native/NativeShutterTest';
import type { ShutterStatus } from '../../native/NativeShutterTest';

export type ShutterAction =
  | 'openAccessibilitySettings'
  | 'startTest'
  | 'cancelTest'
  | 'startPairing'
  | 'endPairing'
  | 'approvePairing'
  | 'approvePairingWithPreview';

export function useShutterTest() {
  const [status, setStatus] = useState<ShutterStatus | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!NativeShutterTest) {
      return;
    }
    const shutterTest = NativeShutterTest;
    let revision = 0;
    let mounted = true;

    async function refresh() {
      const request = ++revision;
      try {
        const nextStatus = await shutterTest.getStatus();
        if (mounted && request === revision) {
          setStatus(nextStatus);
          setError(null);
        }
      } catch {
        if (mounted && request === revision) {
          setError('Could not read the shutter test status. Reopen the app.');
        }
      }
    }

    const statusSubscription = shutterTest.onStatusChanged(nextStatus => {
      ++revision;
      setStatus(nextStatus);
      setError(null);
    });
    const appSubscription = AppState.addEventListener('change', state => {
      if (state === 'active') {
        refresh();
      }
    });
    refresh();

    return () => {
      mounted = false;
      appSubscription.remove();
      statusSubscription.remove();
    };
  }, []);

  async function run(action: ShutterAction) {
    if (!NativeShutterTest) {
      return;
    }
    setError(null);
    try {
      await NativeShutterTest[action]();
    } catch (actionError) {
      setError(
        actionError instanceof Error
          ? actionError.message
          : 'Could not complete that action. Try again.',
      );
    }
  }

  return { status, error, run, supported: NativeShutterTest !== null };
}
