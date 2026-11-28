import type { CodegenTypes, TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

export type ShutterStatus = {
  available: boolean;
  service: string;
  result: string;
  pairingState?: string;
  pairingCode?: string;
  pairingQr?: string;
  pairingAddress?: string;
  previewStatus?: string;
};

export interface Spec extends TurboModule {
  getStatus(): Promise<ShutterStatus>;
  openAccessibilitySettings(): Promise<void>;
  startTest(): Promise<void>;
  cancelTest(): Promise<void>;
  startPairing(): Promise<void>;
  approvePairing(): Promise<void>;
  approvePairingWithPreview(): Promise<void>;
  endPairing(): Promise<void>;
  readonly onStatusChanged: CodegenTypes.EventEmitter<ShutterStatus>;
}

export default TurboModuleRegistry.get<Spec>('NativeShutterTest');
