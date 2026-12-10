export type AppMode = 'BLOCK' | 'LIMIT' | 'FREE';
export type RequestKind = 'INSTALL' | 'TIME';
export type RequestStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'AUTO';

export interface AppRuleMsg {
  package: string;
  label: string;
  mode: AppMode;
  dailyMinutes: number;
  bonusMinutes: number;
  bonusDate: string | null;
}

export interface PolicyMsg {
  type: 'policy';
  version: number;
  installBlocked: boolean;
  approveUntilEpochMs: number;
  resetTime: string;
  apps: AppRuleMsg[];
}

export interface UsageAppMsg {
  package: string;
  label: string;
  usedSeconds: number;
}

export interface UsageMsg {
  date: string;
  apps: UsageAppMsg[];
}

export interface LocationMsg {
  lat: number;
  lon: number;
  accuracyM: number | null;
  provider: string | null;
  timestampMs: number;
  batteryPct: number | null;
}

export interface AppInfoMsg {
  package: string;
  label: string;
  system: boolean;
}

export interface RequestMsg {
  id: string;
  kind: RequestKind;
  package: string | null;
  label: string | null;
  minutes: number | null;
  message: string | null;
}

export interface AlertMsg {
  id: string;
  kind: string;
  message: string | null;
}

export interface DeviceView {
  id: string;
  name: string;
  online: boolean;
  lastSeenMs: number | null;
  batteryPct: number | null;
  isDeviceOwner: boolean;
  model: string | null;
  androidVersion: string | null;
  appVersion: string | null;
  policy: PolicyMsg;
  usage: UsageMsg;
  location: LocationMsg | null;
  apps: AppInfoMsg[];
  requests: RequestMsg[];
  alerts: AlertMsg[];
}
