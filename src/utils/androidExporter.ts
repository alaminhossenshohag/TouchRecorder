import JSZip from 'jszip';

const androidRawFiles = import.meta.glob<string>(
  ['/android/**/*', '/.github/workflows/*.yml'],
  {
    query: '?raw',
    import: 'default',
    eager: true,
  }
);

export interface ProjectFileEntry {
  path: string;
  label: string;
  content: string;
}

export function getAndroidProjectFiles(): ProjectFileEntry[] {
  return Object.entries(androidRawFiles)
    .map(([rawPath, content]) => {
      const normalized = rawPath.startsWith('/') ? rawPath.slice(1) : rawPath;
      const parts = normalized.split('/');
      const label = parts[parts.length - 1] || normalized;
      return {
        path: normalized,
        label,
        content,
      };
    })
    .sort((a, b) => a.path.localeCompare(b.path));
}

export async function downloadAndroidProjectZip(): Promise<void> {
  const zip = new JSZip();
  const files = getAndroidProjectFiles();

  for (const file of files) {
    zip.file(file.path, file.content);
  }

  const blob = await zip.generateAsync({ type: 'blob' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = 'TouchRecorder-Android.zip';
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}
