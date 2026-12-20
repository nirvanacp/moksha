import React from 'react';
import { useRouter } from '@moksha/react';

export function Help() {
  const { navigate } = useRouter();
  return <button onClick={() => navigate({ url: 'https://example.com/help' })}>Help</button>;
}
