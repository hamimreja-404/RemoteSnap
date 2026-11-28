import { StatusBar } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { ShutterTestScreen } from './src/features/shutter-test/ShutterTestScreen';

function App() {
  return (
    <SafeAreaProvider>
      <StatusBar barStyle="dark-content" />
      <ShutterTestScreen />
    </SafeAreaProvider>
  );
}

export default App;
