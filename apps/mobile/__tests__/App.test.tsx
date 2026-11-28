/**
 * @format
 */

import { ScrollView, Text, TextInput } from 'react-native';
import ReactTestRenderer from 'react-test-renderer';
import App from '../App';
import NativeShutterTest from '../src/native/NativeShutterTest';

jest.setTimeout(20_000);

jest.mock('react-native-safe-area-context', () => {
  const { View } = jest.requireActual('react-native');
  return { SafeAreaProvider: View, SafeAreaView: View };
});

jest.mock('../src/native/NativeShutterTest', () => ({
  __esModule: true,
  default: {
    getStatus: jest.fn(),
    openAccessibilitySettings: jest.fn().mockResolvedValue(undefined),
    startPairing: jest.fn().mockResolvedValue(undefined),
    endPairing: jest.fn().mockResolvedValue(undefined),
    onStatusChanged: jest.fn().mockReturnValue({ remove: jest.fn() }),
  },
}));

const nativeModule = jest.mocked(NativeShutterTest);
if (!nativeModule) {
  throw new Error('Missing shutter test mock');
}

async function renderApp() {
  let app: ReactTestRenderer.ReactTestRenderer | undefined;
  await ReactTestRenderer.act(async () => {
    app = ReactTestRenderer.create(<App />);
  });
  if (!app) {
    throw new Error('Could not render the test screen');
  }
  return app;
}

test('offers Accessibility settings before the shutter service connects', async () => {
  nativeModule.getStatus.mockResolvedValue({
    available: true,
    service: 'disabled',
    result: 'IDLE',
  });
  const app = await renderApp();
  const button = app.root.findByProps({ label: 'Open Accessibility settings' });
  expect(button.findByType(Text).props.children).toBe(
    'Open Accessibility settings',
  );

  await ReactTestRenderer.act(async () => {
    button.props.onPress();
  });
  expect(nativeModule.openAccessibilitySettings).toHaveBeenCalledTimes(1);
  ReactTestRenderer.act(() => app.unmount());
});

test('asks the user to verify a photo after Android reports a shutter action', async () => {
  nativeModule.getStatus.mockResolvedValue({
    available: true,
    service: 'ready',
    result: 'SHUTTER_PRESSED',
  });
  const app = await renderApp();
  await ReactTestRenderer.act(async () => {
    app.root.findByProps({ label: 'Open shutter test' }).props.onPress();
  });
  const messages = app.root
    .findAllByType(Text)
    .map(node => node.props.children);
  expect(messages).toContain('Shutter pressed. Check Gallery for a new photo.');
  ReactTestRenderer.act(() => app.unmount());
});

test('shows Remote Shutter first and starts discovery without an address field', async () => {
  nativeModule.getStatus.mockResolvedValue({
    available: true,
    service: 'ready',
    result: 'IDLE',
    pairingState: 'idle',
  });

  const app = await renderApp();
  const headings = app.root
    .findAllByType(Text)
    .filter(node => node.props.accessibilityRole === 'header')
    .map(node => node.props.children);
  expect(headings).toEqual([
    'RemoteSnap',
    'Remote Shutter',
    'Local shutter test',
  ]);
  expect(app.root.findAllByType(TextInput)).toHaveLength(0);
  expect(app.root.findAllByType(ScrollView)).toHaveLength(0);
  const button = app.root.findByProps({ label: 'Start session' });
  expect(button.props.disabled).toBe(false);
  await ReactTestRenderer.act(async () => {
    button.props.onPress();
  });
  expect(nativeModule.startPairing).toHaveBeenCalledWith();
  ReactTestRenderer.act(() => app.unmount());
});

test('shows the QR first, offers manual pairing, and ends the session on Back', async () => {
  const idle = { available: true, service: 'ready', result: 'IDLE' };
  nativeModule.getStatus.mockResolvedValue({
    ...idle,
    pairingState: 'waiting',
    pairingQr: 'data:image/png;base64,cXI=',
    pairingCode: '123456',
    pairingAddress: 'http://10.0.0.2:8787',
  });
  const app = await renderApp();

  function hasText(label: string) {
    return app.root
      .findAllByType(Text)
      .some(node => node.props.children === label);
  }

  async function press(label: string) {
    const button = app.root
      .findAllByProps({ accessibilityRole: 'button' })
      .find(
        node =>
          typeof node.props.onPress === 'function' &&
          node.findAllByType(Text).some(text => text.props.children === label),
      );
    if (!button) throw new Error(`Missing button ${label}`);
    await ReactTestRenderer.act(async () => button.props.onPress());
  }

  expect(hasText('123456')).toBe(false);
  await press('Use pairing code');
  expect(hasText('123456')).toBe(true);
  await press('Show QR code');
  expect(hasText('123456')).toBe(false);

  const subscription = nativeModule.onStatusChanged.mock.lastCall?.[0];
  nativeModule.endPairing.mockImplementationOnce(async () => {
    subscription?.({ ...idle, pairingState: 'idle' });
  });
  await press('Back');
  expect(nativeModule.endPairing).toHaveBeenCalledTimes(1);
  expect(hasText('Start session')).toBe(true);
  ReactTestRenderer.act(() => app.unmount());
});
