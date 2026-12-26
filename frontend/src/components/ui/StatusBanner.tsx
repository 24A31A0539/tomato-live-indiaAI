import { AlertCircle, CheckCircle2, Info, ShieldAlert } from 'lucide-react';
import type { ReactNode } from 'react';

type Tone = 'info' | 'success' | 'warning' | 'error';

interface StatusBannerProps {
  tone: Tone;
  title?: string;
  children: ReactNode;
  className?: string;
}

const TONE_STYLES: Record<Tone, string> = {
  info: 'border-ink-200 bg-cream-100 text-ink-800',
  success: 'border-herb-100 bg-herb-50 text-herb-700',
  warning: 'border-saffron-100 bg-saffron-50 text-amber-900',
  error: 'border-tomato-200 bg-tomato-50 text-tomato-700',
};

export function StatusBanner({ tone, title, children, className = '' }: StatusBannerProps) {
  const Icon =
    tone === 'success'
      ? CheckCircle2
      : tone === 'warning'
        ? ShieldAlert
        : tone === 'error'
          ? AlertCircle
          : Info;

  return (
    <div
      role={tone === 'error' ? 'alert' : 'status'}
      className={`flex items-start gap-3 rounded-2xl border p-4 text-sm leading-relaxed ${TONE_STYLES[tone]} ${className}`}
    >
      <Icon className="mt-0.5 h-4 w-4 shrink-0" />
      <div className="min-w-0 flex-1">
        {title && <p className="font-semibold">{title}</p>}
        <div className={title ? 'mt-0.5 opacity-95' : ''}>{children}</div>
      </div>
    </div>
  );
}
