import React from 'react';
import { Trash2 } from 'lucide-react';
import { RecordedGesture, RecorderMode } from '../types/touch';

interface GestureTimelineProps {
  gestures: RecordedGesture[];
  mode: RecorderMode;
  activeReplayStep: number | null;
  onClear: () => void;
}

export const GestureTimeline: React.FC<GestureTimelineProps> = ({
  gestures,
  mode,
  activeReplayStep,
  onClear,
}) => {
  const totalDurationMs = gestures.reduce((acc, g) => acc + g.delayBeforeMs + g.durationMs, 0);
  const swipeCount = gestures.filter((g) => g.type === 'SWIPE').length;
  const tapCount = gestures.length - swipeCount;

  return (
    <div className="flex h-full flex-col rounded-2xl border border-slate-200 bg-white p-6">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 pb-4">
        <div>
          <h3 className="text-base font-semibold text-slate-900">Recorded Sequence</h3>
          <p className="mt-1 font-mono text-xs tabular-nums text-slate-500">
            {gestures.length} steps · {tapCount} taps · {swipeCount} swipes · {totalDurationMs} ms
            total
          </p>
        </div>

        <button
          type="button"
          disabled={mode !== 'IDLE' || gestures.length === 0}
          onClick={onClear}
          className="inline-flex min-h-[40px] items-center gap-1.5 whitespace-nowrap rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-medium text-slate-700 transition-colors hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-45"
        >
          <Trash2 className="h-3.5 w-3.5" />
          Clear Sequence
        </button>
      </div>

      {gestures.length === 0 ? (
        <div className="flex flex-1 flex-col justify-center py-10 text-sm text-slate-500">
          <p className="font-medium text-slate-800">No touches recorded yet.</p>
          <ol className="mt-3 list-inside list-decimal space-y-2 text-xs leading-relaxed text-slate-600">
            <li>
              Click <span className="font-semibold text-slate-900">Start Record</span> inside the
              phone screen. The floating overlay activates automatically.
            </li>
            <li>
              Perform taps, long presses, swipes, and pauses on the Target Screen.
            </li>
            <li>
              Click <span className="font-semibold text-slate-900">Finished Record</span> on the
              floating overlay (that click is never recorded).
            </li>
            <li>
              Click <span className="font-semibold text-slate-900">Start Replay</span> to watch
              every wait, tap, and swipe replay identically.
            </li>
          </ol>
        </div>
      ) : (
        <div className="mt-4 max-h-[470px] flex-1 space-y-2 overflow-y-auto pr-1">
          {gestures.map((gesture, idx) => {
            const stepNum = idx + 1;
            const isActive = mode === 'REPLAYING' && activeReplayStep === stepNum;
            const start = gesture.points[0];
            const end = gesture.points[gesture.points.length - 1];
            const coordSummary =
              gesture.type === 'SWIPE' && start && end
                ? `(${Math.round(start.x)}, ${Math.round(start.y)}) -> (${Math.round(end.x)}, ${Math.round(end.y)})`
                : start
                  ? `(${Math.round(start.x)}, ${Math.round(start.y)})`
                  : '-';

            return (
              <div
                key={gesture.id}
                className={`flex items-center justify-between gap-3 rounded-xl border px-3.5 py-2.5 text-xs transition-colors ${
                  isActive
                    ? 'border-emerald-500 bg-emerald-50 text-emerald-950'
                    : 'border-slate-200 bg-slate-50/70 text-slate-700'
                }`}
              >
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2 font-medium text-slate-900">
                    <span className="font-mono tabular-nums text-slate-400">#{stepNum}</span>
                    <span>
                      {gesture.type === 'TAP'
                        ? 'Tap'
                        : gesture.type === 'LONG_PRESS'
                          ? 'Long Press'
                          : 'Swipe'}
                    </span>
                    <span className="text-slate-300">·</span>
                    <span className="truncate font-mono tabular-nums text-slate-600">
                      {coordSummary}
                    </span>
                  </div>
                  <div className="mt-1 font-mono text-[11px] tabular-nums text-slate-500">
                    Wait {gesture.delayBeforeMs} ms · Hold {gesture.durationMs} ms ·{' '}
                    {gesture.points.length} pts
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
};
