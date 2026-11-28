import type { ReactNode } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

export const colors = {
  canvas: '#F4F6F8',
  surface: '#FFFFFF',
  border: '#DCE3E8',
  ink: '#142333',
  muted: '#4E6172',
  action: '#195C8E',
  brand: '#287CB6',
  soft: '#ECF3F8',
  pressed: '#DCECF6',
};

export function FeatureCard({
  title,
  children,
}: {
  title: string;
  children: ReactNode;
}) {
  return (
    <View style={styles.card}>
      <Text accessibilityRole="header" style={styles.heading}>
        {title}
      </Text>
      {children}
    </View>
  );
}

export function CardText({
  children,
  live = false,
}: {
  children: ReactNode;
  live?: boolean;
}) {
  return (
    <Text
      accessibilityLiveRegion={live ? 'polite' : undefined}
      style={styles.body}
    >
      {children}
    </Text>
  );
}

export function ActionButton({
  label,
  onPress,
  disabled = false,
  secondary = false,
  icon,
}: {
  label: string;
  onPress: () => void;
  disabled?: boolean;
  secondary?: boolean;
  icon?: 'camera' | 'phone';
}) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPress={onPress}
      style={({ pressed }) => [
        styles.button,
        secondary && styles.secondary,
        pressed && (secondary ? styles.secondaryPressed : styles.pressed),
        disabled && styles.disabled,
      ]}
    >
      {icon && (
        <Icon name={icon} color={secondary ? colors.action : colors.surface} />
      )}
      <Text style={[styles.buttonLabel, secondary && styles.secondaryLabel]}>
        {label}
      </Text>
    </Pressable>
  );
}

export function Icon({
  name,
  color = colors.action,
}: {
  name: 'camera' | 'phone' | 'back';
  color?: string;
}) {
  return (
    <View
      accessible={false}
      importantForAccessibility="no-hide-descendants"
      style={styles.icon}
    >
      {name === 'back' && (
        <View style={[styles.arrow, { borderColor: color }]} />
      )}
      {name === 'camera' && (
        <View style={[styles.camera, { borderColor: color }]}>
          <View style={[styles.lens, { borderColor: color }]} />
          <View style={[styles.cameraTop, { backgroundColor: color }]} />
        </View>
      )}
      {name === 'phone' && (
        <View style={[styles.phone, { borderColor: color }]}>
          <View style={[styles.phoneDot, { backgroundColor: color }]} />
        </View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    gap: 10,
    borderWidth: 1,
    borderColor: colors.border,
    borderRadius: 18,
    backgroundColor: colors.surface,
    padding: 16,
  },
  heading: { fontSize: 21, fontWeight: '700', color: colors.ink },
  body: { fontSize: 15, lineHeight: 21, color: colors.muted },
  button: {
    minHeight: 48,
    borderRadius: 12,
    backgroundColor: colors.action,
    padding: 10,
    flexDirection: 'row',
    gap: 8,
    alignItems: 'center',
    justifyContent: 'center',
  },
  secondary: {
    backgroundColor: colors.surface,
    borderColor: colors.border,
    borderWidth: 1,
  },
  pressed: { backgroundColor: '#10374E' },
  secondaryPressed: { backgroundColor: colors.pressed },
  disabled: { opacity: 0.5 },
  buttonLabel: {
    fontSize: 16,
    fontWeight: '700',
    color: colors.surface,
    textAlign: 'center',
    flexShrink: 1,
  },
  secondaryLabel: { color: colors.action },
  icon: {
    width: 22,
    height: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  arrow: {
    width: 10,
    height: 10,
    borderTopWidth: 2,
    borderLeftWidth: 2,
    transform: [{ rotate: '-45deg' }],
  },
  camera: {
    width: 20,
    height: 14,
    borderWidth: 1.8,
    borderRadius: 4,
    alignItems: 'center',
    justifyContent: 'center',
  },
  lens: { width: 7, height: 7, borderWidth: 1.5, borderRadius: 4 },
  cameraTop: {
    position: 'absolute',
    width: 7,
    height: 3,
    top: -4,
    borderRadius: 1.5,
  },
  phone: {
    width: 12,
    height: 19,
    borderWidth: 1.8,
    borderRadius: 4,
    alignItems: 'center',
    justifyContent: 'flex-end',
    paddingBottom: 2,
  },
  phoneDot: { width: 3, height: 3, borderRadius: 2 },
});
