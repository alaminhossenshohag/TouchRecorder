import { useCallback, useEffect, useState } from 'react';
import { Download } from 'lucide-react';
import { AndroidCodeSection } from './components/AndroidCodeSection';
import { GestureTimeline } from './components/GestureTimeline';
import { PhoneSimulator } from './components/PhoneSimulator';
import { RecordedGesture, RecorderMode } from './types/touch';
import { downloadAndroidProjectZip } from './utils/androidExporter';

const STORAGE_KEY = 'touch_recorder_saved_gestures_v1';

export default function App() {
  const [gestures, setGestures] = useState<RecordedGesture[]>(() => {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) return parsed;
      }
    } catch {
      // ignore invalid stored state
    }
    return [];
  });

  const [mode, setMode] = useState<RecorderMode>('IDLE');
  const [activeReplayStep, setActiveReplayStep] = useState<number | null>(null);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(gestures));
    } catch {
      // ignore storage quota issues
    }
  }, [gestures]);

  const handleStartRecord = useCallback(() => {
    setGestures([]);
    setActiveReplayStep(null);
    setMode('RECORDING');
  }, []);

  const handleFinishRecord = useCallback(() => {
    setMode('IDLE');
  }, []);

  const handleStartReplay = useCallback(() => {
    if (gestures.length === 0) return;
    setActiveReplayStep(1);
    setMode('REPLAYING');
  }, [gestures.length]);

  const handleStopReplay = useCallback(() => {
    setActiveReplayStep(null);
    setMode('IDLE');
  }, []);

  const handleReplayComplete = useCallback(() => {
    setActiveReplayStep(null);
    setMode('IDLE');
  }, []);

  const handleGestureCaptured = useCallback((gesture: RecordedGesture) => {
    setGestures((prev) => [...prev, gesture]);
  }, []);

  const handleClear = useCallback(() => {
    setGestures([]);
    localStorage.removeItem(STORAGE_KEY);
  }, []);

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900">
      {/* Top Bar Contract: Brand wordmark — Nav links — 1 Primary Action */}
      <header className="sticky top-0 z-30 border-b border-slate-200 bg-white/90 backdrop-blur-md">
        <div className="mx-auto flex max-w-6xl items-center justify-between gap-8 px-6 py-3.5">
          <a
            href="#top"
            className="flex shrink-0 items-center gap-2.5 whitespace-nowrap text-lg font-bold tracking-tight text-slate-900"
          >
            <img
              src="/assets/app_logo.png"
              alt="Touch Recorder"
              className="h-8 w-8 rounded-lg object-cover"
            />
            <span>Touch Recorder</span>
          </a>

          <nav className="hidden items-center gap-6 text-sm font-medium text-slate-600 md:flex">
            <a
              href="#simulator"
              className="shrink-0 whitespace-nowrap transition-colors hover:text-slate-900"
            >
              Simulator
            </a>
            <a
              href="#timeline"
              className="shrink-0 whitespace-nowrap transition-colors hover:text-slate-900"
            >
              Timeline
            </a>
            <a
              href="#android-code"
              className="shrink-0 whitespace-nowrap transition-colors hover:text-slate-900"
            >
              Android Code
            </a>
            <a
              href="#apk-guide"
              className="shrink-0 whitespace-nowrap transition-colors hover:text-slate-900"
            >
              APK Release
            </a>
          </nav>

          <div className="shrink-0">
            <button
              type="button"
              onClick={() => downloadAndroidProjectZip()}
              className="inline-flex min-h-[40px] shrink-0 items-center gap-2 whitespace-nowrap rounded-xl bg-slate-900 px-4 py-2 text-xs font-semibold text-white transition-colors hover:bg-slate-800"
            >
              <Download className="h-3.5 w-3.5" />
              Download ZIP
            </button>
          </div>
        </div>
      </header>

      <main id="top" className="mx-auto max-w-6xl space-y-10 px-6 py-8">
        {/* Hero Intro */}
        <section className="max-w-2xl">
          <h1
            className="text-3xl font-bold tracking-tight text-slate-900 sm:text-4xl"
            style={{ textWrap: 'balance' }}
          >
            Record exact mobile taps, swipes, and wait timings.
          </h1>
          <p className="mt-3 text-base leading-relaxed text-slate-600">
            Test the interactive 3-button workflow below—Start Record, Finished Record, and Start
            Replay—while clicks on the app buttons and floating overlay stay excluded.
          </p>
        </section>

        {/* Primary Workspace: Phone Simulator + Recorded Sequence Timeline */}
        <section
          id="simulator"
          className="grid grid-cols-1 items-stretch gap-8 lg:grid-cols-12"
        >
          <div className="flex justify-center lg:col-span-5">
            <PhoneSimulator
              mode={mode}
              gestures={gestures}
              activeReplayStep={activeReplayStep}
              onStartRecord={handleStartRecord}
              onFinishRecord={handleFinishRecord}
              onStartReplay={handleStartReplay}
              onStopReplay={handleStopReplay}
              onGestureCaptured={handleGestureCaptured}
              onReplayStepChange={setActiveReplayStep}
              onReplayComplete={handleReplayComplete}
            />
          </div>

          <div id="timeline" className="lg:col-span-7">
            <GestureTimeline
              gestures={gestures}
              mode={mode}
              activeReplayStep={activeReplayStep}
              onClear={handleClear}
            />
          </div>
        </section>

        {/* Native Android Source Files */}
        <AndroidCodeSection />

        {/* GitHub APK Build & Release Summary */}
        <section id="apk-guide" className="rounded-2xl border border-slate-200 bg-white p-6">
          <h2 className="text-lg font-semibold text-slate-900">
            GitHub Actions APK Build Checklist
          </h2>
          <p className="mt-1 text-sm text-slate-500">
            Use the included workflow in <span className="font-mono">.github/workflows/android.yml</span>{' '}
            to compile and download <span className="font-mono">TouchRecorder-debug.apk</span> or a
            signed <span className="font-mono">TouchRecorder.apk</span> directly from your phone.
          </p>

          <div className="mt-5 grid grid-cols-1 gap-4 sm:grid-cols-3">
            <div className="rounded-xl border border-slate-200 bg-slate-50 p-4">
              <p className="text-xs font-semibold text-slate-900">01. Connect &amp; Push</p>
              <p className="mt-1.5 text-xs leading-relaxed text-slate-600">
                Create a GitHub repository and push the project (or upload the extracted Android ZIP
                contents including <span className="font-mono">.github/workflows/android.yml</span>).
              </p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50 p-4">
              <p className="text-xs font-semibold text-slate-900">02. Automated CI Build</p>
              <p className="mt-1.5 text-xs leading-relaxed text-slate-600">
                GitHub Actions runs JUnit tests, Android lint, and builds the APK on{' '}
                <span className="font-mono">ubuntu-latest</span> with JDK 17 &amp; Gradle 8.7.
              </p>
            </div>
            <div className="rounded-xl border border-slate-200 bg-slate-50 p-4">
              <p className="text-xs font-semibold text-slate-900">03. Download &amp; Install</p>
              <p className="mt-1.5 text-xs leading-relaxed text-slate-600">
                Download the APK from Actions Artifacts or Releases, allow browser install permission
                once, then enable Overlay + Accessibility Service inside Android Settings.
              </p>
            </div>
          </div>
        </section>

        {/* Support Footer */}
        <footer className="flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-slate-200 bg-white px-6 py-4">
          <div>
            <p className="text-sm font-semibold text-slate-900">Support</p>
            <p className="text-xs text-slate-500">Direct Telegram · @alaminhossainshohag</p>
          </div>
          <a
            href="https://t.me/alaminhossainshohag"
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex min-h-[42px] items-center gap-2.5 whitespace-nowrap rounded-xl border border-sky-500 bg-sky-50 px-4 py-2 text-xs font-semibold text-sky-800 transition-colors hover:bg-sky-100"
          >
            <svg viewBox="0 0 240 240" className="h-5 w-5 shrink-0" aria-hidden="true">
              <circle cx="120" cy="120" r="120" fill="#26A5E4" />
              <path
                fill="#FFFFFF"
                d="M54.3 118.8c35-15.2 58.3-25.3 70-30.1 33.3-13.9 40.3-16.3 44.8-16.4 1 0 3.2.2 4.6 1.4 1.2 1 1.5 2.3 1.7 3.3.2 1 .4 3.1.2 4.8-1.8 19-9.6 65.1-13.6 86.3-1.7 9-5 12-8.2 12.3-7 .6-12.3-4.6-19-9-10.6-6.9-16.5-11.2-26.8-18-11.9-7.8-4.2-12.1 2.6-19.1 1.8-1.8 32.5-29.8 33.1-32.3.1-.3.1-1.5-.6-2.1-.7-.6-1.7-.4-2.5-.2-1.1.2-17.9 11.4-50.6 33.5-4.8 3.3-9.1 4.9-13 4.8-4.3-.1-12.5-2.4-18.7-4.4-7.5-2.4-13.5-3.7-13-7.9.3-2.2 3.3-4.4 8.9-6.7z"
              />
            </svg>
            <span>Telegram Support</span>
          </a>
        </footer>
      </main>
    </div>
  );
}
