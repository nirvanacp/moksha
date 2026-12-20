import { useRenderer } from '@moksha/react-native';

export function useSettingsCheck() {
  const session = useRenderer();
  return () => session.verifyAccount('main');
}
