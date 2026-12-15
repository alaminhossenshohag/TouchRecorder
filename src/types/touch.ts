export type GestureType = 'TAP' | 'LONG_PRESS' | 'SWIPE' | 'BACK';

export type RecorderMode = 'IDLE' | 'RECORDING' | 'REPLAYING';

export interface TouchPoint {
  x: number;
  y: number;
  tOffsetMs: number;
}

export interface RecordedGesture {
  id: number;
  points: TouchPoint[];
  durationMs: number;
  delayBeforeMs: number;
  type: GestureType;
}

export interface ReplayCursorState {
  visible: boolean;
  x: number;
  y: number;
  pressed: boolean;
  trail: TouchPoint[];
}
