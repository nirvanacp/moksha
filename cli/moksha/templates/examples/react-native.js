import { useRenderer } from '@moksha/react-native';

export function useWebsiteSettingsCheck() {
  const session = useRenderer();
  return async () => {
    if (!('verifyAccount' in session) || typeof session.verifyAccount !== 'function') return false;
    return session.verifyAccount('main');
  };
}
