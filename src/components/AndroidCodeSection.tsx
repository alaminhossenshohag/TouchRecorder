import React, { useMemo, useState } from 'react';
import { Check, Copy, Download, FileCode2 } from 'lucide-react';
import { downloadAndroidProjectZip, getAndroidProjectFiles } from '../utils/androidExporter';

const PRIORITY_FILES = [
  'android/app/src/main/java/com/touchrecorder/app/MainActivity.kt',
  'android/app/src/main/java/com/touchrecorder/app/service/TouchAccessibilityService.kt',
  'android/app/src/main/java/com/touchrecorder/app/model/TouchModels.kt',
  'android/app/src/main/java/com/touchrecorder/app/data/GestureRepository.kt',
  'android/app/src/main/AndroidManifest.xml',
  '.github/workflows/android.yml',
];

export const AndroidCodeSection: React.FC = () => {
  const files = useMemo(() => {
    const all = getAndroidProjectFiles();
    const prioritized = PRIORITY_FILES.map((p) => all.find((f) => f.path === p)).filter(
      (f): f is NonNullable<typeof f> => Boolean(f)
    );
    const others = all.filter((f) => !PRIORITY_FILES.includes(f.path));
    return [...prioritized, ...others];
  }, []);

  const [selectedPath, setSelectedPath] = useState<string>(
    files[0]?.path ?? 'android/app/src/main/java/com/touchrecorder/app/MainActivity.kt'
  );
  const [copied, setCopied] = useState(false);

  const selectedFile = files.find((f) => f.path === selectedPath) ?? files[0];

  const handleCopy = async () => {
    if (!selectedFile) return;
    await navigator.clipboard.writeText(selectedFile.content);
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  return (
    <section id="android-code" className="rounded-2xl border border-slate-200 bg-white p-6">
      <div className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-100 pb-4">
        <div>
          <h2 className="text-lg font-semibold text-slate-900">
            Native Android Source &amp; GitHub APK Workflow
          </h2>
          <p className="mt-1 text-sm text-slate-500">
            Kotlin + Jetpack Compose + Material 3 + AccessibilityService ({files.length} project
            files)
          </p>
        </div>

        <button
          type="button"
          onClick={() => downloadAndroidProjectZip()}
          className="inline-flex min-h-[44px] items-center gap-2 whitespace-nowrap rounded-xl border border-slate-900 bg-slate-900 px-4 py-2 text-xs font-semibold text-white transition-colors hover:bg-slate-800"
        >
          <Download className="h-4 w-4" />
          Download Android Project (.zip)
        </button>
      </div>

      {/* File Selector Tabs */}
      <div className="mt-4 flex gap-1.5 overflow-x-auto pb-2">
        {files.map((file) => {
          const active = file.path === selectedFile?.path;
          return (
            <button
              key={file.path}
              type="button"
              onClick={() => setSelectedPath(file.path)}
              className={`inline-flex min-h-[36px] shrink-0 items-center gap-1.5 whitespace-nowrap rounded-lg border px-3 py-1.5 text-xs font-medium transition-colors ${
                active
                  ? 'border-sky-600 bg-sky-50 text-sky-800'
                  : 'border-slate-200 bg-slate-50 text-slate-600 hover:bg-slate-100 hover:text-slate-900'
              }`}
            >
              <FileCode2 className="h-3.5 w-3.5" />
              {file.label}
            </button>
          );
        })}
      </div>

      {/* Selected File Viewer */}
      {selectedFile && (
        <div className="mt-3 overflow-hidden rounded-xl border border-slate-200 bg-slate-950">
          <div className="flex items-center justify-between border-b border-slate-800 px-4 py-2.5 text-xs text-slate-400">
            <span className="truncate font-mono">{selectedFile.path}</span>
            <button
              type="button"
              onClick={handleCopy}
              className="inline-flex shrink-0 items-center gap-1.5 whitespace-nowrap rounded-md px-2 py-1 text-slate-300 hover:bg-slate-800 hover:text-white"
            >
              {copied ? <Check className="h-3.5 w-3.5 text-emerald-400" /> : <Copy className="h-3.5 w-3.5" />}
              {copied ? 'Copied' : 'Copy'}
            </button>
          </div>
          <pre className="max-h-[420px] overflow-auto p-4 font-mono text-xs leading-relaxed text-slate-200">
            <code>{selectedFile.content}</code>
          </pre>
        </div>
      )}
    </section>
  );
};
