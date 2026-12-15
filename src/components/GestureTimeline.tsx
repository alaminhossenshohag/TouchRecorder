import React from 'react';
import { Trash2 } from 'lucide-react';
import { RecordedGesture, RecorderMode } from '../types/touch';

interface GestureTimelineProps {
  gestures: RecordedGesture[];
  mode: RecorderMode;
  activeReplayStep: number | null;
  onClear: () => void;
}

function formatDuration(ms: number): string {
  if (ms >= 1000) {
    return `${(ms / 1000).toFixed(2)}s (${ms} ms)`;
  }
  return `${ms} ms`;
}

function describeGesture(gesture: RecordedGesture): { title: string; detail: string } {
  if (gesture.type === 'BACK') {
    return { title: 'Back Button Press', detail: 'System Back navigation' };
  }
  const start = gesture.points[0];
  const end = gesture.points[gesture.points.length - 1];
  if (!start || !end) {
    return { title: gesture.type, detail: `Duration ${formatDuration(gesture.durationMs)}` };
  }

  const sx = Math.round(start.x);
  const sy = Math.round(start.y);
  const ex = Math.round(end.x);
  const ey = Math.round(end.y);

  if (gesture.type === 'TAP') {
    return {
      title: `Click at (${sx}, ${sy})`,
      detail: `Pressed ${formatDuration(gesture.durationMs)}`,
    };
  }

  if (gesture.type === 'LONG_PRESS') {
    return {
      title: `Long Press at (${sx}, ${sy})`,
      detail: `Held ${formatDuration(gesture.durationMs)}`,
    };
  }

  const dx = ex - sx;
  const dy = ey - sy;
  const dist = Math.round(Math.hypot(dx, dy));
  const direction =
    Math.abs(dy) >= Math.abs(dx)
      ? dy < 0
        ? `Scroll Down / Swipe Up (${Math.abs(dy)} px)`
        : `Scroll Up / Swipe Down (${Math.abs(dy)} px)`
      : dx < 0
        ? `Swipe Left (${Math.abs(dx)} px)`
        : `Swipe Right (${Math.abs(dx)} px)`;

  return {
    title: direction,
    detail: `From (${sx}, ${sy}) to (${ex}, ${ey}) · ${dist} px · ${formatDuration(gesture.durationMs)}`,
  };
}

export const GestureTimeline: React.FC<GestureTimelineProps> = ({
  gestures,
  mode,
  activeReplayStep,
  onClear,
}) => {
  const totalDurationMs = gestures.reduce((acc, g) => acc + g.delayBeforeMs + g.durationMs, 0);
  const swipeCount = gestures.filter((g) => g.type === 'SWIPE').length;
  const holdCount = gestures.filter((g) => g.type === 'LONG_PRESS').length;
  const clickCount = gestures.length - swipeCount - holdCount;

  return (
    <div className="flex h-full flex-col rounded-2xl border border-slate-200 bg-white p-6">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 pb-4">
        <div>
          <h3 className="text-base font-semibold text-slate-900">Recording Action Box</h3>
          <p className="mt-1 font-mono text-xs tabular-nums text-slate-500">
            {gestures.length === 0
              ? 'Blank log · Waiting for recording'
              : `${gestures.length} steps · ${clickCount} click · ${holdCount} hold · ${swipeCount} swipe · ${formatDuration(totalDurationMs)}`}
          </p>
        </div>

        <button
          type="button"
          disabled={mode !== 'IDLE' || gestures.length === 0}
          onClick={onClear}
          className="inline-flex min-h-[40px] items-center gap-1.5 whitespace-nowrap rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 transition-colors hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-45"
        >
          <Trash2 className="h-3.5 w-3.5" />
          Clear Box
        </button>
      </div>

      {/* Scrollable Log Box */}
      <div className="mt-4 flex-1 rounded-xl border border-slate-200 bg-slate-50/70 p-4">
        {gestures.length === 0 ? (
          <div className="flex h-full min-h-[260px] flex-col justify-center text-sm text-slate-500">
            <p className="font-medium text-slate-800">Blank Action Box — No actions recorded yet.</p>
            <p className="mt-2 text-xs leading-relaxed text-slate-500">
              Every click coordinate, wait duration, long press duration, and scroll up/down pixel
              distance appears here during recording.
            </p>
          </div>
        ) : (
          <div className="max-h-[440px] space-y-2 overflow-y-auto pr-1">
            {gestures.map((gesture, idx) => {
              const stepNum = idx + 1;
              const isActive = mode === 'REPLAYING' && activeReplayStep === stepNum;
              const info = describeGesture(gesture);

              return (
                <div
                  key={gesture.id}
                  className={`rounded-xl border px-3.5 py-2.5 text-xs transition-colors ${
                    isActive
                      ? 'border-emerald-500 bg-emerald-50 text-emerald-950'
                      : 'border-slate-200 bg-white text-slate-700'
                  }`}
                >
                  <div className="flex flex-wrap items-center gap-1.5 font-medium text-slate-900">
                    <span className="font-mono tabular-nums text-slate-400">#{stepNum}</span>
                    <span>Wait {formatDuration(gesture.delayBeforeMs)}</span>
                    <span className="text-slate-300">-&gt;</span>
                    <span>{info.title}</span>
                  </div>
                  <div className="mt-1 font-mono text-[11px] tabular-nums text-slate-500">
                    {info.detail}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
};
