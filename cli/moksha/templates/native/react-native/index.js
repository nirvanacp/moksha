import React, { useEffect, useState, useRef } from 'react';
import { AppRegistry, FlatList, Pressable, Text, View } from 'react-native';
import { showMokshaSettings, MokshaProvider, openNative, onAttachment, projectedStore, useRenderer, useRow, useSelection } from '@moksha/react-native';

function Row({ store, id }) {
  const title = useRow(store, id);
  return <Text style={{ fontSize: 20, paddingVertical: 12 }}>{title}</Text>;
}

function Entries({ store, retry }) {
  const keys = useSelection(store, snapshot => snapshot.keys);
  const status = useSelection(store, snapshot => snapshot.status);
  const [refreshing, setRefreshing] = useState(false);
  if (status === "error") return <Button label="Retry entries" onPress={retry} />;
  return <FlatList data={keys} keyExtractor={key => key}
    renderItem={({ item }) => <Row store={store} id={item} />}
    ListEmptyComponent={<Text>{status === 'error' ? 'Unable to load entries' : 'Loading…'}</Text>}
    refreshing={refreshing} onRefresh={async () => {
      setRefreshing(true);
      try { await store.refresh(); } catch { /* The feed exposes its error status. */ }
      finally { setRefreshing(false); }
    }} />;
}

function SettingsGear() {
  return <Pressable accessibilityRole="button" accessibilityLabel="Moksha Settings" onPress={showMokshaSettings}
    style={({ pressed }) => ({ width: 48, height: 48, alignSelf: 'flex-end', alignItems: 'center',
      justifyContent: 'center', opacity: pressed ? .55 : 1 })}>
    <Text style={{ fontSize: 26, color: '#332b22' }}>⚙︎</Text>
  </Pressable>;
}

function Button({ label, onPress, disabled }) {
  return <Pressable accessibilityRole="button" disabled={disabled} onPress={onPress}
    style={({ pressed }) => ({ minHeight: 52, justifyContent: 'center', alignItems: 'center',
      backgroundColor: pressed ? '#592035' : '#8B243F', borderRadius: 16, opacity: disabled ? 0.5 : 1 })}>
    <Text style={{ fontSize: 17, color: 'white' }}>{label}</Text>
  </Pressable>;
}

function Reader() {
  const client = useRenderer();
  const [attempt, setAttempt] = useState(0);
  const [store, setStore] = useState(null);
  const [status, setStatus] = useState('Ready');
  const busy = useRef(false);
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    const feed = projectedStore(Promise.resolve(client), {
      query: { context: 'main', feed: 'entries', arguments: {}, ownerScope: 'memory', projection: ['title'], cache: 'memory' },
      range: { start: 0, end: 32 },
    }, row => row.title);
    setStore(feed);
    return () => { feed.close().catch(() => {}); };
  }, [client, attempt]);

  async function toggle() {
    if (busy.current) return;
    busy.current = true;
    setSaving(true);
    setStatus('Saving…');
    try {
      const target = { context: 'main', command: 'select', target: 'page' };
      if (!await client.verifyAccount('main')) throw Error('Account unavailable');
      const id = String(Date.now());
      const key = { ...target, submissionId: id, attemptId: id, beforeRevision: await client.actionRevision(target) };
      const receipt = await client.perform(key, {}).outcome;
      if (receipt.status === 'confirmed') await client.markReviewed(key);
      setStatus('Bookmark: ' + receipt.status);
    } catch { setStatus('Check the page before retrying'); }
    finally { busy.current = false; setSaving(false); }
  }
  return <View style={{ flex: 1, padding: 24, paddingVertical: 56, gap: 16, backgroundColor: '#fff9e9' }}>
    <View style={{ flexDirection: 'row', alignItems: 'center' }}>
      <Text accessibilityRole="header" style={{ flex: 1, fontSize: 28, fontWeight: '700' }}>Reading room</Text>
      <SettingsGear />
    </View>
    <Text accessibilityLiveRegion="polite">{status}</Text>
    {store && <Entries store={store} retry={() => setAttempt(value => value + 1)} />}
    <Button label="Toggle bookmark" disabled={saving} onPress={toggle} />
    <Button label="View website" onPress={() => client.showWebsite('main')
      .catch(() => setStatus('Website unavailable'))} />
  </View>;
}

function App() {
  const [generation, restart] = useState(0);
  const [attached, setAttached] = useState(true);
  useEffect(() => onAttachment(setAttached), []);
  if (!attached) return null;
  const settings = <SettingsGear />;
  return <MokshaProvider key={generation} open={openNative} pending={<View style={{ padding: 56 }}><Text>Opening…</Text>{settings}</View>}
    failed={() => <View style={{ padding: 56 }}><Text>Session unavailable</Text>{settings}
      <Button label="Reconnect" onPress={() => restart(value => value + 1)} /></View>}><Reader /></MokshaProvider>;
}

AppRegistry.registerComponent('Reader', () => App);
