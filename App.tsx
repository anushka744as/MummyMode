import React, {useCallback, useEffect, useState} from 'react';
import {
  AppState,
  FlatList,
  Image,
  Modal,
  NativeModules,
  PermissionsAndroid,
  Platform,
  Pressable,
  ScrollView,
  StatusBar,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  ToastAndroid,
  View,
} from 'react-native';
import {DateTimePickerAndroid} from '@react-native-community/datetimepicker';

const {MummyModule} = NativeModules;

const C = {
  bg: '#1C100B',
  card: '#2B1A12',
  line: '#4A3426',
  cream: '#FFF3E6',
  muted: '#D9B99B',
  amber: '#F59E0B',
  red: '#DC2626',
  green: '#22C55E',
};

type Settings = {
  enabled: boolean;
  testMode: boolean;
  fakeCall: boolean;
  startMin: number;
  endMin: number;
  blocked: string[];
  photoUri: string | null;
  papaPhotoUri: string | null;
  momVoice: boolean;
  papaVoice: boolean;
  todayCount: number;
  history: {day: string; count: number}[];
  hasUsage: boolean;
  canOverlay: boolean;
};

type AppInfo = {pkg: string; label: string; icon: string};

const NAMES: Record<string, string> = {
  'com.instagram.android': 'Instagram',
  'com.google.android.youtube': 'YouTube',
};

// Mummy's grading: fewer catches this week = better marks.
const gradeFor = (n: number) => (n === 0 ? 'A+' : n <= 2 ? 'A' : n <= 5 ? 'B' : n <= 9 ? 'C' : n <= 14 ? 'D' : 'F');
const REMARKS: Record<string, string> = {
  'A+': 'Shabaash beta! Mummy ko tum pe garv hai.',
  A: 'Accha hai, bas thoda aur dhyan do.',
  B: 'Thoda aur mehnat karo, beta.',
  C: 'Result aane do, phir baat karte hain.',
  D: 'Papa ko batana padega...',
  F: 'Phone mere paas jama karo. Abhi!',
};
const gradeColor = (g: string) => (g[0] === 'A' ? C.green : g === 'B' ? C.amber : C.red);

const fmt = (m: number) => {
  const h = Math.floor(m / 60);
  const mm = String(m % 60).padStart(2, '0');
  return `${h % 12 === 0 ? 12 : h % 12}:${mm} ${h < 12 ? 'AM' : 'PM'}`;
};

export default function App() {
  const [s, setS] = useState<Settings | null>(null);
  const [picking, setPicking] = useState(false);
  const [apps, setApps] = useState<AppInfo[] | null>(null);
  const [query, setQuery] = useState('');

  const load = useCallback(async () => setS(await MummyModule.getSettings()), []);

  useEffect(() => {
    load();
    MummyModule.getInstalledApps().then(setApps).catch(() => setApps([]));
    // refresh permission status when coming back from system settings
    const sub = AppState.addEventListener('change', st => st === 'active' && load());
    return () => sub.remove();
  }, [load]);

  if (!s) return null;

  const update = (patch: Partial<Settings>) => {
    const next = {...s, ...patch};
    setS(next);
    MummyModule.saveSettings(next.testMode, next.startMin, next.endMin, next.blocked);
  };

  const toggle = async (on: boolean) => {
    if (on && !(s.hasUsage && s.canOverlay)) {
      ToastAndroid.show('Pehle dono permissions do!', ToastAndroid.LONG);
      return;
    }
    if (on && Platform.OS === 'android' && Platform.Version >= 33) {
      await PermissionsAndroid.request('android.permission.POST_NOTIFICATIONS');
    }
    MummyModule.saveSettings(s.testMode, s.startMin, s.endMin, s.blocked);
    MummyModule.setEnabled(on);
    setS({...s, enabled: on});
  };

  const pickTime = (isStart: boolean) => {
    const cur = isStart ? s.startMin : s.endMin;
    const value = new Date();
    value.setHours(Math.floor(cur / 60), cur % 60, 0, 0);
    DateTimePickerAndroid.open({
      value,
      mode: 'time',
      onChange: (_e, d) => {
        if (!d) return;
        const m = d.getHours() * 60 + d.getMinutes();
        update(isStart ? {startMin: m} : {endMin: m});
      },
    });
  };

  const toggleApp = (pkg: string) =>
    update({blocked: s.blocked.includes(pkg) ? s.blocked.filter(p => p !== pkg) : [...s.blocked, pkg]});

  const labelOf = (pkg: string) => apps?.find(a => a.pkg === pkg)?.label ?? NAMES[pkg] ?? pkg;
  const iconOf = (pkg: string) => apps?.find(a => a.pkg === pkg)?.icon;
  const shown = (apps ?? []).filter(a => a.label.toLowerCase().includes(query.trim().toLowerCase()));

  const uploadPhoto = async (who: 'mom' | 'papa') => {
    try {
      if (await MummyModule.pickPhoto(who)) {
        await load();
        ToastAndroid.show(who === 'papa' ? 'Papa ki photo set ho gayi!' : 'Mummy ki photo set ho gayi!', ToastAndroid.SHORT);
      }
    } catch {
      ToastAndroid.show('Could not use that photo', ToastAndroid.LONG);
    }
  };

  const removePhoto = async (who: 'mom' | 'papa') => {
    MummyModule.removePhoto(who);
    await load();
  };

  const uploadVoice = async (who: 'mom' | 'papa') => {
    try {
      if (await MummyModule.pickVoice(who)) {
        await load();
        ToastAndroid.show('Awaaz set ho gayi!', ToastAndroid.SHORT);
      }
    } catch {
      ToastAndroid.show("Couldn't use that file. Try an mp3 or m4a.", ToastAndroid.LONG);
    }
  };

  const removeVoice = async (who: 'mom' | 'papa') => {
    MummyModule.removeVoice(who);
    await load();
  };

  const renderVoice = (who: 'mom' | 'papa', has: boolean, sub: string) => (
    <View style={[styles.card, styles.row]}>
      <View style={{flex: 1}}>
        <Text style={styles.rowTitle}>{has ? 'Custom voice' : 'No voice yet'}</Text>
        <Text style={styles.rowSub}>{has ? 'Plays on the overlay' : sub}</Text>
      </View>
      <View style={{gap: 8, alignItems: 'flex-end'}}>
        <Pressable onPress={() => uploadVoice(who)} style={styles.smallBtn}>
          <Text style={styles.smallBtnText}>{has ? 'Change' : 'Upload'}</Text>
        </Pressable>
        {has ? (
          <View style={{flexDirection: 'row', gap: 16}}>
            <Pressable onPress={() => MummyModule.testVoice(who)} hitSlop={8}>
              <Text style={[styles.removeText, {color: C.amber}]}>Play / Stop</Text>
            </Pressable>
            <Pressable onPress={() => removeVoice(who)} hitSlop={8}>
              <Text style={styles.removeText}>Remove</Text>
            </Pressable>
          </View>
        ) : null}
      </View>
    </View>
  );

  const renderPhoto = (who: 'mom' | 'papa', uri: string | null, sub: string) => (
    <View style={[styles.card, styles.row]}>
      {uri ? (
        <Image source={{uri}} style={styles.thumb} />
      ) : (
        <View style={[styles.thumb, styles.thumbEmpty]}>
          <Text style={styles.rowSub}>None</Text>
        </View>
      )}
      <View style={{flex: 1}}>
        <Text style={styles.rowTitle}>{uri ? 'Custom photo' : 'Default art'}</Text>
        <Text style={styles.rowSub}>{sub}</Text>
      </View>
      <View style={{gap: 8, alignItems: 'flex-end'}}>
        <Pressable onPress={() => uploadPhoto(who)} style={styles.smallBtn}>
          <Text style={styles.smallBtnText}>{uri ? 'Change' : 'Upload'}</Text>
        </Pressable>
        {uri ? (
          <Pressable onPress={() => removePhoto(who)} hitSlop={8}>
            <Text style={styles.removeText}>Remove</Text>
          </Pressable>
        ) : null}
      </View>
    </View>
  );

  const preview = () => {
    if (!s.canOverlay) {
      ToastAndroid.show('Allow "Display over other apps" first', ToastAndroid.LONG);
      return;
    }
    MummyModule.previewOverlay();
  };

  const total = s.history.reduce((a, h) => a + h.count, 0);
  const grade = gradeFor(total);
  const maxCount = Math.max(3, ...s.history.map(h => h.count));

  const window = `${fmt(s.startMin)} to ${fmt(s.endMin)}`;

  return (
    <View style={styles.root}>
      <StatusBar barStyle="light-content"/>
      <ScrollView contentContainerStyle={styles.body}>
        <View style={styles.header}>
          <Image source={require('./assets/mummy-icon.png')} style={styles.logo} />
          <View style={{flex: 1}}>
            <Text style={styles.title}>Mummy Mode</Text>
            <Text style={styles.tagline}>No Instagram after midnight. Mummy's orders.</Text>
          </View>
        </View>

        {/* status */}
        <View style={[styles.status, {backgroundColor: s.enabled ? C.amber : C.card}]}>
          <View style={{flex: 1}}>
            <Text style={[styles.statusTitle, {color: s.enabled ? C.bg : C.cream}]}>
              {s.enabled ? 'Mummy is watching' : 'Mummy is sleeping'}
            </Text>
            <Text style={[styles.statusSub, {color: s.enabled ? '#4A2E10' : C.muted}]}>
              {s.testMode ? 'Test mode: triggers anytime' : `Active ${window}`}
            </Text>
          </View>
          <Switch
            value={s.enabled}
            onValueChange={toggle}
            trackColor={{false: C.line, true: '#7C4A03'}}
            thumbColor={s.enabled ? C.cream : C.muted}
          />
        </View>

        <Label>Report card</Label>
        <View style={[styles.card, {padding: 16}]}>
          <View style={styles.row}>
            <View style={[styles.gradeBox, {borderColor: gradeColor(grade)}]}>
              <Text style={[styles.gradeText, {color: gradeColor(grade)}]}>{grade}</Text>
            </View>
            <View style={{flex: 1}}>
              <Text style={styles.rowTitle}>
                {s.todayCount === 0 ? 'Aaj ek baar bhi nahi pakde gaye' : `Aaj ${s.todayCount} baar pakde gaye`}
              </Text>
              <Text style={styles.rowSub}>{REMARKS[grade]}</Text>
              <Text style={[styles.rowSub, {marginTop: 2}]}>
                This week: {total} {total === 1 ? 'catch' : 'catches'}
              </Text>
            </View>
          </View>
          <View style={styles.bars}>
            {s.history.map((h, i) => (
              <View key={i} style={styles.barCol}>
                <Text style={styles.barCount}>{h.count || ''}</Text>
                <View
                  style={[
                    styles.bar,
                    {height: 6 + (h.count / maxCount) * 44, backgroundColor: h.count ? C.amber : C.line},
                  ]}
                />
                <Text style={styles.barDay}>{h.day.slice(0, 3)}</Text>
              </View>
            ))}
          </View>
        </View>

        <Label>Permissions</Label>
        <View style={styles.card}>
          <PermRow
            title="Usage access"
            granted={s.hasUsage}
            onAllow={() => MummyModule.openUsageSettings()}
          />
          <View style={styles.divider} />
          <PermRow
            title="Display over other apps"
            granted={s.canOverlay}
            onAllow={() => MummyModule.openOverlaySettings()}
          />
        </View>

        <Label>Bedtime</Label>
        <View style={styles.timeRow}>
          <TimeBox label="From" value={fmt(s.startMin)} onPress={() => pickTime(true)} />
          <TimeBox label="To" value={fmt(s.endMin)} onPress={() => pickTime(false)} />
        </View>

        <View style={[styles.card, styles.row, {marginTop: 12}]}>
          <View style={{flex: 1}}>
            <Text style={styles.rowTitle}>Test mode</Text>
            <Text style={styles.rowSub}>Trigger anytime, for filming</Text>
          </View>
          <Switch
            value={s.testMode}
            onValueChange={v => update({testMode: v})}
            trackColor={{false: C.line, true: '#7C4A03'}}
            thumbColor={s.testMode ? C.amber : C.muted}
          />
        </View>

        <View style={[styles.card, styles.row, {marginTop: 12}]}>
          <View style={{flex: 1}}>
            <Text style={styles.rowTitle}>Mummy calls first</Text>
            <Text style={styles.rowSub}>Fake incoming call before the overlay</Text>
          </View>
          <Switch
            value={s.fakeCall}
            onValueChange={v => {
              setS({...s, fakeCall: v});
              MummyModule.setFakeCall(v);
            }}
            trackColor={{false: C.line, true: '#7C4A03'}}
            thumbColor={s.fakeCall ? C.amber : C.muted}
          />
        </View>

        <Label>Blocked apps</Label>
        <View style={styles.card}>
          {s.blocked.map(pkg => (
            <View key={pkg}>
              <View style={styles.row}>
                {iconOf(pkg) ? (
                  <Image source={{uri: `data:image/png;base64,${iconOf(pkg)}`}} style={styles.appIcon} />
                ) : null}
                <View style={{flex: 1}}>
                  <Text style={styles.rowTitle}>{labelOf(pkg)}</Text>
                  <Text style={styles.rowSub}>{pkg}</Text>
                </View>
                <Pressable hitSlop={12} onPress={() => toggleApp(pkg)}>
                  <Text style={styles.remove}>✕</Text>
                </Pressable>
              </View>
              <View style={styles.divider} />
            </View>
          ))}
          <Pressable style={styles.row} onPress={() => setPicking(true)}>
            <Text style={[styles.rowTitle, {color: C.amber}]}>+ Add app</Text>
          </Pressable>
        </View>

        <Label>Mummy's photo</Label>
        {renderPhoto('mom', s.photoUri, 'Shown on the overlay')}

        <Label>Papa's photo (appears from the 5th catch)</Label>
        {renderPhoto('papa', s.papaPhotoUri, 'Papa takes over when Mummy is ignored 5 times')}

        <Label>Mummy's voice</Label>
        {renderVoice('mom', s.momVoice, 'Upload an mp3 / m4a clip of Mummy')}

        <Label>Papa's voice (falls back to Mummy's)</Label>
        {renderVoice('papa', s.papaVoice, 'Optional: a clip of Papa')}

        <Pressable style={styles.preview} onPress={preview}>
          <Text style={styles.previewText}>Preview Mummy</Text>
        </Pressable>
      </ScrollView>

      <Modal visible={picking} animationType="slide" onRequestClose={() => setPicking(false)}>
        <View style={[styles.root, {paddingTop: (StatusBar.currentHeight || 44) + 8}]}>
          <View style={styles.pickHeader}>
            <Text style={styles.title}>Pick apps</Text>
            <Pressable onPress={() => {setPicking(false); setQuery('');}} style={styles.smallBtn}>
              <Text style={styles.smallBtnText}>Done</Text>
            </Pressable>
          </View>
          <TextInput
            style={styles.search}
            value={query}
            onChangeText={setQuery}
            placeholder="Search apps"
            placeholderTextColor={C.muted}
            autoCapitalize="none"
            autoCorrect={false}
          />
          {apps === null ? (
            <Text style={[styles.rowSub, {padding: 20}]}>Loading apps…</Text>
          ) : (
            <FlatList
              data={shown}
              keyExtractor={a => a.pkg}
              contentContainerStyle={{paddingHorizontal: 20, paddingBottom: 40}}
              renderItem={({item}) => {
                const on = s.blocked.includes(item.pkg);
                return (
                  <Pressable style={styles.row} onPress={() => toggleApp(item.pkg)}>
                    <Image source={{uri: `data:image/png;base64,${item.icon}`}} style={styles.appIcon} />
                    <Text style={[styles.rowTitle, {flex: 1}]}>{item.label}</Text>
                    <View style={[styles.check, on && styles.checkOn]}>
                      {on ? <Text style={styles.checkMark}>✓</Text> : null}
                    </View>
                  </Pressable>
                );
              }}
            />
          )}
        </View>
      </Modal>
    </View>
  );
}

const Label = ({children}: {children: string}) => (
  <Text style={styles.label}>{children.toUpperCase()}</Text>
);

const PermRow = ({title, granted, onAllow}: {title: string; granted: boolean; onAllow: () => void}) => (
  <View style={styles.row}>
    <Text style={[styles.rowTitle, {flex: 1}]}>{title}</Text>
    {granted ? (
      <Text style={styles.allowed}>Allowed</Text>
    ) : (
      <Pressable onPress={onAllow} style={styles.smallBtn}>
        <Text style={styles.smallBtnText}>Allow</Text>
      </Pressable>
    )}
  </View>
);

const TimeBox = ({label, value, onPress}: {label: string; value: string; onPress: () => void}) => (
  <Pressable style={styles.timeBox} onPress={onPress}>
    <Text style={styles.rowSub}>{label}</Text>
    <Text style={styles.timeValue}>{value}</Text>
  </Pressable>
);

const styles = StyleSheet.create({
  root: {flex: 1, backgroundColor: C.bg, paddingTop: StatusBar.currentHeight || 44},
  body: {padding: 20, paddingBottom: 40},
  header: {flexDirection: 'row', alignItems: 'center', gap: 14, marginBottom: 20, marginTop: 8},
  logo: {width: 60, height: 60, borderRadius: 16},
  title: {fontSize: 28, fontWeight: '800', color: C.cream},
  tagline: {fontSize: 14, color: C.muted, marginTop: 2},
  status: {flexDirection: 'row', alignItems: 'center', borderRadius: 20, padding: 18},
  statusTitle: {fontSize: 20, fontWeight: '800'},
  statusSub: {fontSize: 14, marginTop: 2},
  label: {fontSize: 12, fontWeight: '700', letterSpacing: 1.2, color: C.amber, marginTop: 24, marginBottom: 8},
  card: {backgroundColor: C.card, borderRadius: 16, paddingHorizontal: 16},
  row: {flexDirection: 'row', alignItems: 'center', paddingVertical: 14, gap: 10},
  rowTitle: {fontSize: 16, fontWeight: '600', color: C.cream},
  rowSub: {fontSize: 13, color: C.muted},
  divider: {height: StyleSheet.hairlineWidth, backgroundColor: C.line},
  allowed: {color: C.green, fontWeight: '700', fontSize: 15},
  smallBtn: {backgroundColor: C.amber, borderRadius: 20, paddingHorizontal: 18, paddingVertical: 8},
  smallBtnText: {color: C.bg, fontWeight: '800', fontSize: 14},
  timeRow: {flexDirection: 'row', gap: 12},
  timeBox: {flex: 1, backgroundColor: C.card, borderRadius: 16, padding: 16},
  timeValue: {fontSize: 24, fontWeight: '800', color: C.cream, marginTop: 2},
  remove: {color: C.muted, fontSize: 18},
  gradeBox: {width: 64, height: 64, borderRadius: 16, borderWidth: 3, alignItems: 'center', justifyContent: 'center'},
  gradeText: {fontSize: 30, fontWeight: '900'},
  bars: {flexDirection: 'row', alignItems: 'flex-end', justifyContent: 'space-between', marginTop: 8, height: 88},
  barCol: {flex: 1, alignItems: 'center', justifyContent: 'flex-end', gap: 4},
  bar: {width: 18, borderRadius: 6},
  barCount: {color: C.cream, fontSize: 12, fontWeight: '700', height: 16},
  barDay: {color: C.muted, fontSize: 11},
  appIcon: {width: 40, height: 40, borderRadius: 10},
  pickHeader: {flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: 20, marginBottom: 12},
  search: {marginHorizontal: 20, marginBottom: 8, backgroundColor: C.card, color: C.cream, borderRadius: 14, paddingHorizontal: 16, paddingVertical: 10, fontSize: 16},
  check: {width: 26, height: 26, borderRadius: 13, borderWidth: 2, borderColor: C.line, alignItems: 'center', justifyContent: 'center'},
  checkOn: {backgroundColor: C.amber, borderColor: C.amber},
  checkMark: {color: C.bg, fontWeight: '900', fontSize: 15},
  removeText: {color: C.muted, fontSize: 13, textDecorationLine: 'underline'},
  thumb: {width: 64, height: 64, borderRadius: 12},
  thumbEmpty: {backgroundColor: C.bg, alignItems: 'center', justifyContent: 'center'},
  input: {flex: 1, color: C.cream, borderBottomWidth: 1, borderColor: C.line, paddingVertical: 4},
  preview: {
    marginTop: 28,
    borderRadius: 24,
    borderWidth: 2,
    borderColor: C.amber,
    paddingVertical: 15,
    alignItems: 'center',
  },
  previewText: {color: C.amber, fontWeight: '800', fontSize: 17},
});
