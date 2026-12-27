import React, { createContext, useContext, useEffect, useRef, useState } from 'react';
import { AccessibilityInfo, Animated, AppRegistry, Easing, Pressable, ScrollView, StatusBar, Text, useColorScheme, View } from 'react-native';
import { showMokshaSettings, MokshaProvider, onAttachment, openNative, useRenderer } from '@moksha/react-native';

// The app's one screen. MokshaProvider opens a session, which loads the website behind it.
//
// page.ts already reads the website's title and text. README.md shows how to put them on this screen.

const SITE = '__HOST__';
const MOKSHA = '@nirvanacp/moksha';

// Change these colours to give the app its own look.
const light = { paper: '#fbf7ef', ink: '#1e1419', muted: '#5e5157', accent: '#5e1a14', onAccent: '#ffffff' };
const dark = { paper: '#15181d', ink: '#e9eaed', muted: '#9da3ae', accent: '#efa37f', onAccent: '#2a120a' };
const useColors = () => useColorScheme() === 'dark' ? dark : light;
const TopInset = createContext(0);

/** The height of the status bar comes from MainActivity.kt, so the first frame already leaves room for it. */
const Root = ({ topInset = 0 }) => <TopInset.Provider value={topInset}><App /></TopInset.Provider>;

/** Opens a session with the hidden website. Moksha shows its own "Try again" bar when the website does not load. */
function App() {
  const [generation, restart] = useState(0);
  const [attached, setAttached] = useState(true);
  useEffect(() => onAttachment(setAttached), []);
  if (!attached) return <Screen />;
  // A session that ended cannot be used again, so Reconnect opens a new one.
  return <MokshaProvider key={generation} open={openNative} pending={<Screen />}
    failed={() => <Screen reconnect={() => restart(value => value + 1)} />}><Connected /></MokshaProvider>;
}

const Connected = () => <Screen client={useRenderer()} />;

function Screen({ client, reconnect }) {
  const c = useColors();
  const top = useContext(TopInset);
  // The website opens in a sheet with this title and the app's own background.
  const sheet = title => ({ title, color: Number('0xff' + c.paper.slice(1)) });
  const showSite = () => client.showWebsite('main', { sheet: sheet(SITE) }).catch(() => {});
  // GitHub is another website, so it opens in a browser over the app without this site's session.
  const showMoksha = () => client.openLink('main', 'https://github.com/nirvanacp/moksha', sheet(MOKSHA)).catch(() => {});
  return <View style={{ flex: 1, backgroundColor: c.paper }}>
    <StatusBar translucent backgroundColor="transparent" barStyle={c === dark ? 'light-content' : 'dark-content'} />
    <View style={{ paddingTop: top, paddingHorizontal: 16 }}><SettingsGear /></View>
    <ScrollView contentContainerStyle={{ flexGrow: 1, alignItems: 'center', justifyContent: 'center',
      paddingHorizontal: 24, paddingTop: 24, paddingBottom: 48 }}>
      <Logo size={200} />
      <Text accessibilityRole="header" style={{ marginTop: 32, fontSize: 28, lineHeight: 38, fontWeight: '700',
        textAlign: 'center', color: c.ink }}>{'Build Yourself\nSomething Personal'}</Text>
      <Pressable accessibilityRole="link" disabled={!client} onPress={showMoksha}
        style={{ minHeight: 48, marginTop: 4, justifyContent: 'center' }}>
        <Text style={{ fontSize: 16, textAlign: 'center', color: c.muted }}>
          Built with <Text style={{ color: c.accent }}>{MOKSHA}</Text>
        </Text>
      </Pressable>
      <Button label={reconnect ? 'Reconnect' : 'Visit ' + SITE} disabled={!client && !reconnect} onPress={reconnect ?? showSite} />
    </ScrollView>
  </View>;
}

function SettingsGear() {
  return <Pressable accessibilityRole="button" accessibilityLabel="Moksha Settings" onPress={showMokshaSettings}
    style={({ pressed }) => ({ width: 48, height: 48, alignSelf: 'flex-end', alignItems: 'center',
      justifyContent: 'center', opacity: pressed ? .55 : 1 })}>
    <Text style={{ fontSize: 26, color: useColors().ink }}>⚙︎</Text>
  </Pressable>;
}

function Button({ label, onPress, disabled }) {
  const c = useColors();
  return <Pressable accessibilityRole="button" disabled={disabled} onPress={onPress}
    style={({ pressed }) => ({ minHeight: 48, marginTop: 12, paddingHorizontal: 18, paddingVertical: 12, justifyContent: 'center',
      borderRadius: 14, backgroundColor: c.accent, opacity: disabled ? .45 : pressed ? .8 : 1 })}>
    <Text style={{ fontSize: 15, fontWeight: '500', textAlign: 'center', color: c.onAccent }}>{label}</Text>
  </Pressable>;
}

/**
 * The outlined Moksha logo, turning once every 12 seconds. Put your own image here.
 * The numbers come from brand/chakra/ in github.com/nirvanacp/moksha, on a 736 by 736 grid.
 */
function Logo({ size }) {
  const { accent } = useColors();
  const turn = useRef(new Animated.Value(0)).current;
  useEffect(() => {
    const spin = Animated.loop(Animated.timing(turn, { toValue: 1, duration: 12000, easing: Easing.linear, useNativeDriver: true }));
    // Stays still when the phone is set to remove animations.
    const follow = still => { if (still) spin.stop(); else spin.start(); };
    let current = true;
    AccessibilityInfo.isReduceMotionEnabled().then(still => { if (current) follow(still); });
    const changes = AccessibilityInfo.addEventListener('reduceMotionChanged', follow);
    return () => { current = false; changes.remove(); spin.stop(); };
  }, [turn]);
  const unit = size / 736;
  // A circle with a line 32 wide, centred on its radius.
  const ring = (radius, centre = 368) => <View style={{ position: 'absolute', left: (352 - radius) * unit, top: (centre - radius - 16) * unit,
    width: (2 * radius + 32) * unit, height: (2 * radius + 32) * unit, borderRadius: size, borderWidth: 32 * unit, borderColor: accent }} />;
  const rotate = turn.interpolate({ inputRange: [0, 1], outputRange: ['0deg', '360deg'] });
  return <Animated.View style={{ width: size, height: size, transform: [{ rotate }] }}>
    {ring(256)}
    {ring(200)}
    {ring(56)}
    {[0, 45, 90, 135, 180, 225, 270, 315].map(angle =>
      <View key={angle} style={{ position: 'absolute', width: size, height: size, transform: [{ rotate: angle + 'deg' }] }}>
        {ring(32, 48)}
        <View style={{ position: 'absolute', left: 352 * unit, top: 168 * unit, width: 32 * unit, height: 144 * unit, backgroundColor: accent }} />
      </View>)}
  </Animated.View>;
}

AppRegistry.registerComponent('App', () => Root);
