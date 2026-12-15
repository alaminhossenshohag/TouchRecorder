import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  Bluetooth,
  GripVertical,
  Layers,
  Pause,
  Play,
  Repeat,
  RotateCcw,
  Square,
  VolumeX,
  Wifi,
} from 'lucide-react';
import {
  GestureType,
  RecordedGesture,
  RecorderMode,
  ReplayCursorState,
  TouchPoint,
} from '../types/touch';

interface PhoneSimulatorProps {
  mode: RecorderMode;
  gestures: RecordedGesture[];
  activeReplayStep: number | null;
  onStartRecord: () => void;
  onFinishRecord: () => void;
  onStartReplay: () => void;
  onStopReplay: () => void;
  onGestureCaptured: (gesture: RecordedGesture) => void;
  onReplayStepChange: (stepIndex: number | null) => void;
  onReplayComplete: () => void;
}

interface Ripple {
  id: number;
  x: number;
  y: number;
  kind: 'live' | 'replay';
}

const SWIPE_THRESHOLD_PX = 18;
const LONG_PRESS_MS = 450;

function classifyGesture(points: TouchPoint[], durationMs: number): GestureType {
  if (points.length < 2) {
    return durationMs >= LONG_PRESS_MS ? 'LONG_PRESS' : 'TAP';
  }
  const first = points[0];
  let maxDist = 0;
  for (const pt of points) {
    const d = Math.hypot(pt.x - first.x, pt.y - first.y);
    if (d > maxDist) maxDist = d;
  }
  if (maxDist >= SWIPE_THRESHOLD_PX) return 'SWIPE';
  if (durationMs >= LONG_PRESS_MS) return 'LONG_PRESS';
  return 'TAP';
}

function simplifyPoints(points: TouchPoint[], minDist = 5): TouchPoint[] {
  if (points.length <= 2) return points;
  const out: TouchPoint[] = [points[0]];
  let last = points[0];
  for (let i = 1; i < points.length - 1; i++) {
    const pt = points[i];
    if (Math.hypot(pt.x - last.x, pt.y - last.y) >= minDist) {
      out.push(pt);
      last = pt;
    }
  }
  const end = points[points.length - 1];
  if (out[out.length - 1] !== end) out.push(end);
  return out;
}

export const PhoneSimulator: React.FC<PhoneSimulatorProps> = ({
  mode,
  gestures,
  activeReplayStep,
  onStartRecord,
  onFinishRecord,
  onStartReplay,
  onStopReplay,
  onGestureCaptured,
  onReplayStepChange,
  onReplayComplete,
}) => {
  const [screenView, setScreenView] = useState<'app' | 'playground'>('app');
  const [isRecordingPaused, setIsRecordingPaused] = useState(false);

  // Repeat limit & delay between runs (5-10s default 7s)
  const [showReplayDialog, setShowReplayDialog] = useState(false);
  const [repeatLimit, setRepeatLimit] = useState<number>(4);
  const [waitBetweenRunsSec, setWaitBetweenRunsSec] = useState<number>(7);
  const [currentRun, setCurrentRun] = useState<number>(1);
  const [waitRemainingSec, setWaitRemainingSec] = useState<number | null>(null);

  // Target Mobile Playground state
  const [counter, setCounter] = useState(0);
  const [toggles, setToggles] = useState({
    wifi: true,
    bluetooth: false,
    silent: false,
  });
  const [swipeOffset, setSwipeOffset] = useState(0);
  const [ripples, setRipples] = useState<Ripple[]>([]);

  // Floating overlay position inside phone screen
  const [overlayPos, setOverlayPos] = useState({ x: 10, y: 50 });
  const overlayDragRef = useRef<{
    dragging: boolean;
    startX: number;
    startY: number;
    origX: number;
    origY: number;
  }>({ dragging: false, startX: 0, startY: 0, origX: 10, origY: 50 });

  // Live capture state
  const screenRef = useRef<HTMLDivElement>(null);
  const swipeZoneRef = useRef<HTMLDivElement>(null);
  const lastGestureEndRef = useRef<number>(performance.now());
  const nextGestureIdRef = useRef<number>(1);
  const activeStrokeRef = useRef<{
    active: boolean;
    downTime: number;
    points: TouchPoint[];
    lastSwipeY: number;
    startedInSwipeZone: boolean;
  }>({
    active: false,
    downTime: 0,
    points: [],
    lastSwipeY: 0,
    startedInSwipeZone: false,
  });
  const [liveTrail, setLiveTrail] = useState<TouchPoint[]>([]);

  // Replay cursor & cancellation
  const [replayCursor, setReplayCursor] = useState<ReplayCursorState>({
    visible: false,
    x: 0,
    y: 0,
    pressed: false,
    trail: [],
  });
  const replayAbortRef = useRef<AbortController | null>(null);
  const replayConfigRef = useRef({ repeatLimit: 4, waitBetweenRunsSec: 7 });

  const spawnRipple = useCallback((x: number, y: number, kind: 'live' | 'replay') => {
    const id = Date.now() + Math.random();
    setRipples((prev) => [...prev.slice(-6), { id, x, y, kind }]);
    setTimeout(() => {
      setRipples((prev) => prev.filter((r) => r.id !== id));
    }, 550);
  }, []);

  // Switch screens cleanly when mode changes
  useEffect(() => {
    if (mode === 'RECORDING') {
      lastGestureEndRef.current = performance.now();
      nextGestureIdRef.current = 1;
      setIsRecordingPaused(false);
      setScreenView('playground');
    } else if (mode === 'REPLAYING') {
      setScreenView('playground');
    } else {
      setIsRecordingPaused(false);
      setWaitRemainingSec(null);
      setLiveTrail([]);
      setReplayCursor({ visible: false, x: 0, y: 0, pressed: false, trail: [] });
    }
  }, [mode]);

  // Execute exact-timing multi-run replay loop
  useEffect(() => {
    if (mode !== 'REPLAYING' || gestures.length === 0) return;

    const { repeatLimit: totalRuns, waitBetweenRunsSec: cooldownSec } = replayConfigRef.current;
    const abortController = new AbortController();
    replayAbortRef.current = abortController;
    const { signal } = abortController;

    const sleep = (ms: number) =>
      new Promise<void>((resolve, reject) => {
        if (signal.aborted) {
          reject(new DOMException('Aborted', 'AbortError'));
          return;
        }
        const timer = window.setTimeout(() => {
          signal.removeEventListener('abort', onAbort);
          resolve();
        }, Math.max(0, ms));
        const onAbort = () => {
          window.clearTimeout(timer);
          reject(new DOMException('Aborted', 'AbortError'));
        };
        signal.addEventListener('abort', onAbort, { once: true });
      });

    const interpolatePoint = (points: TouchPoint[], elapsedMs: number): TouchPoint => {
      if (points.length === 0) return { x: 0, y: 0, tOffsetMs: 0 };
      if (points.length === 1 || elapsedMs <= points[0].tOffsetMs) return points[0];
      const last = points[points.length - 1];
      if (elapsedMs >= last.tOffsetMs) return last;

      for (let i = 0; i < points.length - 1; i++) {
        const a = points[i];
        const b = points[i + 1];
        if (elapsedMs >= a.tOffsetMs && elapsedMs <= b.tOffsetMs) {
          const span = Math.max(1, b.tOffsetMs - a.tOffsetMs);
          const ratio = (elapsedMs - a.tOffsetMs) / span;
          return {
            x: a.x + (b.x - a.x) * ratio,
            y: a.y + (b.y - a.y) * ratio,
            tOffsetMs: elapsedMs,
          };
        }
      }
      return last;
    };

    const runReplay = async () => {
      try {
        await sleep(300);

        for (let run = 1; run <= totalRuns; run++) {
          if (signal.aborted) break;
          setCurrentRun(run);
          setWaitRemainingSec(null);

          for (let i = 0; i < gestures.length; i++) {
            if (signal.aborted) break;
            const gesture = gestures[i];
            onReplayStepChange(i + 1);

            if (gesture.delayBeforeMs > 0) {
              await sleep(gesture.delayBeforeMs);
            }
            if (signal.aborted) break;

            const startPt = gesture.points[0] ?? { x: 160, y: 300, tOffsetMs: 0 };
            const duration = Math.max(40, gesture.durationMs);

            const screenRect = screenRef.current?.getBoundingClientRect();
            const swipeRect = swipeZoneRef.current?.getBoundingClientRect();
            const startInSwipe = Boolean(
              screenRect &&
                swipeRect &&
                screenRect.left + startPt.x >= swipeRect.left &&
                screenRect.left + startPt.x <= swipeRect.right &&
                screenRect.top + startPt.y >= swipeRect.top &&
                screenRect.top + startPt.y <= swipeRect.bottom
            );

            const trail: TouchPoint[] = [startPt];
            let prevY = startPt.y;
            setReplayCursor({
              visible: true,
              x: startPt.x,
              y: startPt.y,
              pressed: true,
              trail: [...trail],
            });

            const startTime = performance.now();
            await new Promise<void>((resolve, reject) => {
              if (signal.aborted) {
                reject(new DOMException('Aborted', 'AbortError'));
                return;
              }
              let rafId = 0;
              const onAbort = () => {
                cancelAnimationFrame(rafId);
                reject(new DOMException('Aborted', 'AbortError'));
              };
              signal.addEventListener('abort', onAbort, { once: true });

              const frame = (now: number) => {
                if (signal.aborted) return;
                const elapsed = now - startTime;
                const pt = interpolatePoint(gesture.points, Math.min(elapsed, duration));
                trail.push(pt);

                if (gesture.type === 'SWIPE' && startInSwipe) {
                  const dy = pt.y - prevY;
                  if (Math.abs(dy) > 0.2) {
                    setSwipeOffset((prev) => Math.max(-140, Math.min(140, prev + dy)));
                  }
                }
                prevY = pt.y;

                setReplayCursor({
                  visible: true,
                  x: pt.x,
                  y: pt.y,
                  pressed: true,
                  trail: trail.slice(-30),
                });

                if (elapsed >= duration) {
                  signal.removeEventListener('abort', onAbort);
                  resolve();
                } else {
                  rafId = requestAnimationFrame(frame);
                }
              };
              rafId = requestAnimationFrame(frame);
            });

            const endPt = gesture.points[gesture.points.length - 1] ?? startPt;
            spawnRipple(endPt.x, endPt.y, 'replay');

            if (gesture.type !== 'SWIPE' && screenRef.current) {
              const rect = screenRef.current.getBoundingClientRect();
              const target = document.elementFromPoint(rect.left + endPt.x, rect.top + endPt.y);
              const clickable = target?.closest('[data-sim-clickable="true"]') as HTMLElement | null;
              if (clickable) {
                clickable.click();
              }
            }

            setReplayCursor((prev) => ({ ...prev, pressed: false }));
            await sleep(90);
          }

          setReplayCursor({ visible: false, x: 0, y: 0, pressed: false, trail: [] });

          if (run < totalRuns && cooldownSec > 0 && !signal.aborted) {
            for (let sec = cooldownSec; sec >= 1; sec--) {
              if (signal.aborted) break;
              setWaitRemainingSec(sec);
              await sleep(1000);
            }
            setWaitRemainingSec(null);
          }
        }

        if (!signal.aborted) {
          onReplayStepChange(null);
          onReplayComplete();
          setScreenView('app');
        }
      } catch (err) {
        if ((err as DOMException)?.name !== 'AbortError') {
          onReplayStepChange(null);
          onReplayComplete();
        }
      }
    };

    runReplay();

    return () => {
      abortController.abort();
      replayAbortRef.current = null;
    };
  }, [mode, gestures, onReplayComplete, onReplayStepChange, spawnRipple]);

  const handleScreenPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (mode !== 'RECORDING' || screenView !== 'playground' || isRecordingPaused) return;
    if ((e.target as HTMLElement).closest('[data-overlay-exclude="true"]')) return;

    const rect = screenRef.current?.getBoundingClientRect();
    if (!rect) return;

    const x = Math.max(0, Math.min(rect.width, e.clientX - rect.left));
    const y = Math.max(0, Math.min(rect.height, e.clientY - rect.top));
    const now = performance.now();
    const startedInSwipe = Boolean((e.target as HTMLElement).closest('[data-sim-swipe-zone="true"]'));

    activeStrokeRef.current = {
      active: true,
      downTime: now,
      points: [{ x, y, tOffsetMs: 0 }],
      lastSwipeY: y,
      startedInSwipeZone: startedInSwipe,
    };
    setLiveTrail([{ x, y, tOffsetMs: 0 }]);
  };

  const handleScreenPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (
      !activeStrokeRef.current.active ||
      mode !== 'RECORDING' ||
      screenView !== 'playground' ||
      isRecordingPaused
    ) {
      return;
    }
    const rect = screenRef.current?.getBoundingClientRect();
    if (!rect) return;

    const x = Math.max(0, Math.min(rect.width, e.clientX - rect.left));
    const y = Math.max(0, Math.min(rect.height, e.clientY - rect.top));
    const tOffsetMs = Math.max(0, Math.round(performance.now() - activeStrokeRef.current.downTime));

    if (activeStrokeRef.current.startedInSwipeZone) {
      const dy = y - activeStrokeRef.current.lastSwipeY;
      setSwipeOffset((prev) => Math.max(-140, Math.min(140, prev + dy)));
      activeStrokeRef.current.lastSwipeY = y;
    }

    const pt: TouchPoint = { x, y, tOffsetMs };
    activeStrokeRef.current.points.push(pt);
    setLiveTrail((prev) => [...prev.slice(-40), pt]);
  };

  const finalizeStroke = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!activeStrokeRef.current.active || mode !== 'RECORDING' || screenView !== 'playground') return;
    const rect = screenRef.current?.getBoundingClientRect();
    if (!rect) return;

    const x = Math.max(0, Math.min(rect.width, e.clientX - rect.left));
    const y = Math.max(0, Math.min(rect.height, e.clientY - rect.top));
    const upTime = performance.now();
    const downTime = activeStrokeRef.current.downTime;
    const durationMs = Math.max(40, Math.round(upTime - downTime));
    const delayBeforeMs = Math.max(0, Math.round(downTime - lastGestureEndRef.current));

    const rawPoints = [
      ...activeStrokeRef.current.points,
      { x, y, tOffsetMs: durationMs },
    ];
    const points = simplifyPoints(rawPoints);
    const type = classifyGesture(points, durationMs);

    activeStrokeRef.current.active = false;
    lastGestureEndRef.current = upTime;
    setLiveTrail([]);
    spawnRipple(x, y, 'live');

    onGestureCaptured({
      id: nextGestureIdRef.current++,
      points,
      durationMs,
      delayBeforeMs,
      type,
    });
  };

  const handleOverlayPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    e.stopPropagation();
    overlayDragRef.current = {
      dragging: true,
      startX: e.clientX,
      startY: e.clientY,
      origX: overlayPos.x,
      origY: overlayPos.y,
    };
    (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
  };

  const handleOverlayPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    e.stopPropagation();
    if (!overlayDragRef.current.dragging) return;
    const dx = e.clientX - overlayDragRef.current.startX;
    const dy = e.clientY - overlayDragRef.current.startY;
    setOverlayPos({
      x: Math.max(6, Math.min(64, overlayDragRef.current.origX + dx)),
      y: Math.max(36, Math.min(540, overlayDragRef.current.origY + dy)),
    });
  };

  const handleOverlayPointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    e.stopPropagation();
    overlayDragRef.current.dragging = false;
  };

  const resetPlayground = () => {
    setCounter(0);
    setToggles({ wifi: true, bluetooth: false, silent: false });
    setSwipeOffset(0);
  };

  const renderSvgPath = (points: TouchPoint[]) => {
    if (points.length < 2) return '';
    return points.map((p, idx) => `${idx === 0 ? 'M' : 'L'} ${p.x.toFixed(1)} ${p.y.toFixed(1)}`).join(' ');
  };

  const launchReplayWithConfig = () => {
    const safeRepeat = Math.max(1, Math.min(999, repeatLimit || 1));
    const safeWait = Math.max(0, Math.min(120, waitBetweenRunsSec || 0));
    replayConfigRef.current = { repeatLimit: safeRepeat, waitBetweenRunsSec: safeWait };
    setShowReplayDialog(false);
    onStartReplay();
  };

  return (
    <div className="flex flex-col items-center">
      {/* Screen switcher + Playground reset above phone */}
      <div className="mb-3 flex w-full max-w-[348px] items-center justify-between gap-2">
        <div className="flex items-center gap-1 rounded-lg bg-slate-200/70 p-1">
          <button
            type="button"
            onClick={() => setScreenView('app')}
            className={`min-h-[36px] whitespace-nowrap rounded-md px-3 py-1.5 text-xs font-medium transition-colors ${
              screenView === 'app'
                ? 'bg-white text-slate-900 shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            Touch Recorder App
          </button>
          <button
            type="button"
            onClick={() => setScreenView('playground')}
            className={`min-h-[36px] whitespace-nowrap rounded-md px-3 py-1.5 text-xs font-medium transition-colors ${
              screenView === 'playground'
                ? 'bg-white text-slate-900 shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            Target Screen
          </button>
        </div>

        <button
          type="button"
          onClick={resetPlayground}
          title="Reset test playground counters and toggles"
          className="inline-flex min-h-[36px] items-center gap-1.5 whitespace-nowrap rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-medium text-slate-600 transition-colors hover:bg-slate-50 hover:text-slate-900"
        >
          <RotateCcw className="h-3.5 w-3.5" />
          Reset
        </button>
      </div>

      {/* Mobile Device Frame */}
      <div className="relative rounded-[36px] border-[6px] border-slate-900 bg-slate-900 p-1.5 shadow-xl">
        <div
          ref={screenRef}
          onPointerDown={handleScreenPointerDown}
          onPointerMove={handleScreenPointerMove}
          onPointerUp={finalizeStroke}
          onPointerCancel={finalizeStroke}
          className="relative h-[610px] w-[328px] select-none overflow-hidden rounded-[28px] bg-slate-50 touch-none"
        >
          {/* Android Status Bar */}
          <div className="flex h-8 items-center justify-between bg-slate-900 px-5 text-[11px] font-medium text-slate-200">
            <span className="font-mono tabular-nums">12:30</span>
            <span className="text-[10px] text-slate-400">
              {screenView === 'app' ? 'com.touchrecorder.app' : 'Target App'}
            </span>
          </div>

          {/* VIEW 1: TOUCH RECORDER APP (3-BUTTON INTERFACE) */}
          {screenView === 'app' ? (
            <div className="flex h-[calc(100%-32px)] flex-col justify-between bg-white p-5">
              <div>
                <div className="flex items-center gap-3">
                  <img
                    src="/assets/app_logo.png"
                    alt="Touch Recorder Logo"
                    className="h-12 w-12 shrink-0 rounded-xl border border-slate-200 object-cover"
                  />
                  <div>
                    <h2 className="text-lg font-bold tracking-tight text-slate-900">
                      Touch Recorder
                    </h2>
                    <p className="text-xs text-slate-500">
                      {mode === 'IDLE' && 'Ready · App & overlay clicks excluded'}
                      {mode === 'RECORDING' && 'Overlay active · Recording touches'}
                      {mode === 'REPLAYING' &&
                        (waitRemainingSec !== null
                          ? `Run ${currentRun}/${replayConfigRef.current.repeatLimit} done · Next in ${waitRemainingSec}s`
                          : `Run ${currentRun}/${replayConfigRef.current.repeatLimit} · Step ${activeReplayStep ?? 1}/${gestures.length}`)}
                    </p>
                  </div>
                </div>

                {/* Exact 3 Buttons Requested */}
                <div className="mt-6 space-y-3 rounded-2xl border border-slate-200 bg-slate-50/60 p-4">
                  <div className="flex items-center justify-between text-xs text-slate-500">
                    <span className="font-semibold">Controls</span>
                    <span className="font-mono tabular-nums">
                      Limit: {repeatLimit}x · Wait: {waitBetweenRunsSec}s
                    </span>
                  </div>

                  {/* 1. Start Record */}
                  <button
                    type="button"
                    disabled={mode !== 'IDLE'}
                    onClick={() => onStartRecord()}
                    className="flex min-h-[50px] w-full items-center justify-center gap-2.5 rounded-xl border-2 border-red-600 bg-red-50 px-4 py-3 text-sm font-semibold text-red-700 transition-transform active:scale-[0.98] disabled:cursor-not-allowed disabled:border-slate-200 disabled:bg-slate-100 disabled:text-slate-400"
                  >
                    <span className="h-3 w-3 rounded-full bg-current" />
                    Start Record
                  </button>

                  {/* 2. Finished Record */}
                  <button
                    type="button"
                    disabled={mode !== 'RECORDING'}
                    onClick={() => onFinishRecord()}
                    className="flex min-h-[50px] w-full items-center justify-center gap-2.5 rounded-xl border-2 border-sky-600 bg-sky-50 px-4 py-3 text-sm font-semibold text-sky-700 transition-transform active:scale-[0.98] disabled:cursor-not-allowed disabled:border-slate-200 disabled:bg-slate-100 disabled:text-slate-400"
                  >
                    <Square className="h-4 w-4 fill-current" />
                    Finished Record
                  </button>

                  {/* 3. Start Replay */}
                  <button
                    type="button"
                    disabled={mode === 'RECORDING' || (mode === 'IDLE' && gestures.length === 0)}
                    onClick={() =>
                      mode === 'REPLAYING' ? onStopReplay() : setShowReplayDialog(true)
                    }
                    className="flex min-h-[50px] w-full items-center justify-center gap-2.5 rounded-xl border-2 border-emerald-600 bg-emerald-50 px-4 py-3 text-sm font-semibold text-emerald-700 transition-transform active:scale-[0.98] disabled:cursor-not-allowed disabled:border-slate-200 disabled:bg-slate-100 disabled:text-slate-400"
                  >
                    {mode === 'REPLAYING' ? (
                      <>
                        <Square className="h-4 w-4 fill-current" />
                        Stop Replay
                      </>
                    ) : (
                      <>
                        <Play className="h-4 w-4 fill-current" />
                        Start Replay
                      </>
                    )}
                  </button>
                </div>
              </div>

              <div className="space-y-2.5">
                <div className="rounded-xl border border-slate-200 bg-slate-50 p-3 text-xs text-slate-600">
                  <p className="font-semibold text-slate-800">
                    {gestures.length === 0
                      ? 'No recording saved yet'
                      : `${gestures.length} gesture${gestures.length === 1 ? '' : 's'} saved`}
                  </p>
                  <p className="mt-0.5 leading-relaxed text-slate-500">
                    Action log updates with clicks, waits, press times, and scroll up/down distances.
                  </p>
                </div>

                <a
                  href="https://t.me/alaminhossainshohag"
                  target="_blank"
                  rel="noopener noreferrer"
                  aria-label="Telegram Support"
                  className="flex items-center justify-between rounded-xl border border-sky-200 bg-sky-50/70 px-3 py-2 text-xs font-semibold text-sky-800 transition-colors hover:bg-sky-100"
                >
                  <span>Support</span>
                  <svg viewBox="0 0 240 240" className="h-6 w-6 shrink-0" aria-hidden="true">
                    <circle cx="120" cy="120" r="120" fill="#26A5E4" />
                    <path
                      fill="#FFFFFF"
                      d="M54.3 118.8c35-15.2 58.3-25.3 70-30.1 33.3-13.9 40.3-16.3 44.8-16.4 1 0 3.2.2 4.6 1.4 1.2 1 1.5 2.3 1.7 3.3.2 1 .4 3.1.2 4.8-1.8 19-9.6 65.1-13.6 86.3-1.7 9-5 12-8.2 12.3-7 .6-12.3-4.6-19-9-10.6-6.9-16.5-11.2-26.8-18-11.9-7.8-4.2-12.1 2.6-19.1 1.8-1.8 32.5-29.8 33.1-32.3.1-.3.1-1.5-.6-2.1-.7-.6-1.7-.4-2.5-.2-1.1.2-17.9 11.4-50.6 33.5-4.8 3.3-9.1 4.9-13 4.8-4.3-.1-12.5-2.4-18.7-4.4-7.5-2.4-13.5-3.7-13-7.9.3-2.2 3.3-4.4 8.9-6.7z"
                    />
                  </svg>
                </a>
              </div>
            </div>
          ) : (
            /* VIEW 2: INTERACTIVE TARGET MOBILE SCREEN (TEST PLAYGROUND) */
            <div className="flex h-[calc(100%-32px)] flex-col gap-3 bg-slate-50 p-4">
              <div>
                <h3 className="text-sm font-bold text-slate-900">Mobile Test Playground</h3>
                <p className="text-[11px] text-slate-500">
                  Tap buttons, flip toggles, or swipe the card pad
                </p>
              </div>

              <div className="rounded-2xl border border-slate-200 bg-white p-3.5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-medium text-slate-500">Tap Counter</span>
                  <span className="font-mono text-2xl font-bold tabular-nums text-slate-900">
                    {counter}
                  </span>
                </div>
                <div className="mt-3 grid grid-cols-3 gap-2">
                  <button
                    type="button"
                    data-sim-clickable="true"
                    onClick={() => setCounter((c) => c - 1)}
                    className="min-h-[44px] rounded-xl border border-slate-200 bg-slate-50 text-sm font-semibold text-slate-800 active:scale-[0.96]"
                  >
                    -1
                  </button>
                  <button
                    type="button"
                    data-sim-clickable="true"
                    onClick={() => setCounter((c) => c + 1)}
                    className="min-h-[44px] rounded-xl border border-sky-600 bg-sky-600 text-sm font-semibold text-white active:scale-[0.96]"
                  >
                    +1
                  </button>
                  <button
                    type="button"
                    data-sim-clickable="true"
                    onClick={() => setCounter(0)}
                    className="min-h-[44px] rounded-xl border border-slate-200 bg-white text-xs font-semibold text-slate-600 active:scale-[0.96]"
                  >
                    Zero
                  </button>
                </div>
              </div>

              <div className="grid grid-cols-3 gap-2">
                {(
                  [
                    { key: 'wifi', label: 'Wi-Fi', Icon: Wifi },
                    { key: 'bluetooth', label: 'BT', Icon: Bluetooth },
                    { key: 'silent', label: 'Silent', Icon: VolumeX },
                  ] as const
                ).map(({ key, label, Icon }) => {
                  const active = toggles[key];
                  return (
                    <button
                      key={key}
                      type="button"
                      data-sim-clickable="true"
                      onClick={() => setToggles((prev) => ({ ...prev, [key]: !prev[key] }))}
                      className={`flex min-h-[56px] flex-col items-center justify-center gap-1 rounded-xl border text-xs font-medium transition-colors active:scale-[0.96] ${
                        active
                          ? 'border-sky-600 bg-sky-50 text-sky-800'
                          : 'border-slate-200 bg-white text-slate-600'
                      }`}
                    >
                      <Icon className="h-4 w-4" />
                      <span>{label}</span>
                    </button>
                  );
                })}
              </div>

              <div
                ref={swipeZoneRef}
                data-sim-swipe-zone="true"
                className="relative flex-1 overflow-hidden rounded-2xl border border-slate-200 bg-white p-3"
              >
                <div className="mb-2 flex items-center justify-between text-[11px] text-slate-500">
                  <span className="font-medium text-slate-700">Swipe &amp; Scroll Area</span>
                  <span className="font-mono tabular-nums">offset {Math.round(swipeOffset)}px</span>
                </div>
                <div
                  className="space-y-2 transition-transform duration-75"
                  style={{ transform: `translateY(${swipeOffset}px)` }}
                >
                  {[
                    'Inbox · Project Sync',
                    'Gallery · Exported Frames',
                    'Maps · Route Preview',
                    'Notes · Daily Checklist',
                    'Settings · Accessibility',
                  ].map((item, idx) => (
                    <div
                      key={item}
                      className="flex items-center justify-between rounded-xl border border-slate-100 bg-slate-50 px-3 py-2.5 text-xs text-slate-700"
                    >
                      <span>{item}</span>
                      <span className="font-mono text-[11px] text-slate-400">0{idx + 1}</span>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          )}

          {/* SVG Path Trail */}
          <svg
            className="pointer-events-none absolute inset-0 z-20 h-full w-full"
            viewBox="0 0 328 610"
          >
            {liveTrail.length >= 2 && (
              <path
                d={renderSvgPath(liveTrail)}
                fill="none"
                stroke="#ef4444"
                strokeWidth="3"
                strokeLinecap="round"
                strokeLinejoin="round"
                strokeOpacity="0.75"
              />
            )}
            {replayCursor.visible && replayCursor.trail.length >= 2 && (
              <path
                d={renderSvgPath(replayCursor.trail)}
                fill="none"
                stroke="#16a34a"
                strokeWidth="3"
                strokeLinecap="round"
                strokeLinejoin="round"
                strokeOpacity="0.8"
              />
            )}
          </svg>

          {/* Touch Ripples */}
          {ripples.map((r) => (
            <span
              key={r.id}
              className={`pointer-events-none absolute z-20 h-8 w-8 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 animate-ping ${
                r.kind === 'live' ? 'border-red-500/80' : 'border-emerald-500/90'
              }`}
              style={{ left: r.x, top: r.y }}
            />
          ))}

          {/* Animated Replay Touch Finger */}
          {replayCursor.visible && (
            <div
              className={`pointer-events-none absolute z-30 flex h-8 w-8 -translate-x-1/2 -translate-y-1/2 items-center justify-center rounded-full border-2 transition-transform duration-75 ${
                replayCursor.pressed
                  ? 'scale-90 border-emerald-600 bg-emerald-500/35'
                  : 'scale-100 border-emerald-500 bg-emerald-400/20'
              }`}
              style={{ left: replayCursor.x, top: replayCursor.y }}
            >
              <span className="h-2.5 w-2.5 rounded-full bg-emerald-600" />
            </div>
          )}

          {/* REPLAY LIMIT & WAIT DIALOG INSIDE PHONE */}
          {showReplayDialog && (
            <div
              data-overlay-exclude="true"
              className="absolute inset-0 z-50 flex items-center justify-center bg-slate-950/55 p-4 backdrop-blur-xs"
            >
              <div className="w-full rounded-2xl border border-slate-200 bg-white p-4 shadow-2xl">
                <div className="flex items-center gap-2 text-slate-900">
                  <Repeat className="h-4 w-4 text-sky-600" />
                  <h3 className="text-sm font-bold">Replay Limit &amp; Delay</h3>
                </div>
                <p className="mt-1 text-[11px] text-slate-500">
                  Koto bar run korben? Ekbar ses hole nirdisto second wait kore abar auto cholbe.
                </p>

                <div className="mt-3">
                  <label className="text-[11px] font-semibold text-slate-700">
                    Repeat Limit (Runs)
                  </label>
                  <div className="mt-1.5 flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => setRepeatLimit((v) => Math.max(1, v - 1))}
                      className="min-h-[36px] min-w-[36px] rounded-lg border border-slate-200 bg-slate-50 text-sm font-bold text-slate-700"
                    >
                      -
                    </button>
                    <input
                      type="number"
                      min={1}
                      max={999}
                      value={repeatLimit}
                      onChange={(e) =>
                        setRepeatLimit(Math.max(1, Math.min(999, Number(e.target.value) || 1)))
                      }
                      className="h-9 w-full rounded-lg border border-slate-300 px-2 text-center font-mono text-sm font-bold text-slate-900"
                    />
                    <button
                      type="button"
                      onClick={() => setRepeatLimit((v) => Math.min(999, v + 1))}
                      className="min-h-[36px] min-w-[36px] rounded-lg border border-slate-200 bg-slate-50 text-sm font-bold text-slate-700"
                    >
                      +
                    </button>
                  </div>
                  <div className="mt-1.5 grid grid-cols-5 gap-1">
                    {[1, 2, 4, 5, 10].map((preset) => (
                      <button
                        key={preset}
                        type="button"
                        onClick={() => setRepeatLimit(preset)}
                        className={`rounded-md border py-1 text-[11px] font-semibold ${
                          repeatLimit === preset
                            ? 'border-sky-600 bg-sky-50 text-sky-700'
                            : 'border-slate-200 text-slate-600'
                        }`}
                      >
                        {preset}x
                      </button>
                    ))}
                  </div>
                </div>

                <div className="mt-3">
                  <label className="text-[11px] font-semibold text-slate-700">
                    Wait between runs: {waitBetweenRunsSec}s
                  </label>
                  <div className="mt-1.5 grid grid-cols-3 gap-1.5">
                    {[5, 7, 10].map((sec) => (
                      <button
                        key={sec}
                        type="button"
                        onClick={() => setWaitBetweenRunsSec(sec)}
                        className={`rounded-md border py-1.5 text-[11px] font-semibold ${
                          waitBetweenRunsSec === sec
                            ? 'border-sky-600 bg-sky-50 text-sky-700'
                            : 'border-slate-200 text-slate-600'
                        }`}
                      >
                        {sec}s
                      </button>
                    ))}
                  </div>
                </div>

                <div className="mt-4 flex items-center justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setShowReplayDialog(false)}
                    className="rounded-lg px-3 py-1.5 text-xs font-medium text-slate-600 hover:bg-slate-100"
                  >
                    Cancel
                  </button>
                  <button
                    type="button"
                    onClick={launchReplayWithConfig}
                    className="rounded-lg border border-emerald-600 bg-emerald-600 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-emerald-500"
                  >
                    Start ({repeatLimit}x)
                  </button>
                </div>
              </div>
            </div>
          )}

          {/* FLOATING OVERLAY (Active during RECORDING — explicitly excluded from capture) */}
          {mode === 'RECORDING' && (
            <div
              data-overlay-exclude="true"
              onPointerDown={(e) => e.stopPropagation()}
              onPointerMove={(e) => e.stopPropagation()}
              onPointerUp={(e) => e.stopPropagation()}
              style={{ left: overlayPos.x, top: overlayPos.y }}
              className="absolute z-40 flex items-center gap-1 rounded-full border border-slate-700 bg-slate-900/95 px-2 py-1 text-white shadow-lg backdrop-blur-md"
            >
              <div
                onPointerDown={handleOverlayPointerDown}
                onPointerMove={handleOverlayPointerMove}
                onPointerUp={handleOverlayPointerUp}
                title="Drag overlay"
                className="flex min-h-[30px] cursor-grab items-center px-0.5 text-slate-400 active:cursor-grabbing"
              >
                <GripVertical className="h-3.5 w-3.5" />
              </div>

              <span className="flex min-w-[34px] items-center gap-1 font-mono text-[11px] font-medium tabular-nums text-slate-200">
                <span
                  className={`h-2 w-2 rounded-full ${
                    isRecordingPaused ? 'bg-amber-400' : 'bg-red-500 animate-pulse'
                  }`}
                />
                {gestures.length}
              </span>

              <button
                type="button"
                data-overlay-exclude="true"
                onClick={(e) => {
                  e.stopPropagation();
                  setIsRecordingPaused((p) => {
                    if (p) lastGestureEndRef.current = performance.now();
                    return !p;
                  });
                }}
                className={`inline-flex min-h-[30px] items-center gap-1 whitespace-nowrap rounded-full px-2.5 py-1 text-[11px] font-semibold text-white ${
                  isRecordingPaused ? 'bg-sky-600' : 'bg-slate-700 hover:bg-slate-600'
                }`}
              >
                {isRecordingPaused ? <Play className="h-3 w-3" /> : <Pause className="h-3 w-3" />}
                {isRecordingPaused ? 'Resume' : 'Pause'}
              </button>

              <button
                type="button"
                data-overlay-exclude="true"
                onClick={(e) => {
                  e.stopPropagation();
                  onFinishRecord();
                }}
                className="min-h-[30px] whitespace-nowrap rounded-full bg-red-600 px-2.5 py-1 text-[11px] font-semibold text-white transition-transform hover:bg-red-500 active:scale-95"
              >
                Finished Record
              </button>
            </div>
          )}

          {/* FLOATING REPLAY / COOLDOWN BADGE (Active during REPLAYING — excluded) */}
          {mode === 'REPLAYING' && (
            <div
              data-overlay-exclude="true"
              className="absolute left-1/2 top-11 z-40 flex -translate-x-1/2 items-center gap-2 rounded-full border border-sky-500/60 bg-slate-900/95 px-3 py-1.5 text-white shadow-lg"
            >
              <Layers className="h-3.5 w-3.5 text-sky-400" />
              <span className="whitespace-nowrap font-mono text-[11px] tabular-nums">
                {waitRemainingSec !== null
                  ? `Run ${currentRun}/${replayConfigRef.current.repeatLimit} done · Wait ${waitRemainingSec}s`
                  : `Run ${currentRun}/${replayConfigRef.current.repeatLimit} · ${activeReplayStep ?? 1}/${gestures.length}`}
              </span>
              <button
                type="button"
                onClick={() => onStopReplay()}
                className="whitespace-nowrap rounded-full bg-red-600 px-2.5 py-0.5 text-[11px] font-semibold text-white hover:bg-red-500"
              >
                Stop
              </button>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
