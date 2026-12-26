import { Link } from 'react-router-dom';

interface BrandLogoProps {
  compact?: boolean;
  inverted?: boolean;
}

export function BrandLogo({ compact = false, inverted = false }: BrandLogoProps) {
  return (
    <Link
      to="/"
      className="group inline-flex items-center gap-2.5 focus:outline-none"
      aria-label="Tomato Live home"
    >
      <span className="relative flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-tomato-500 shadow-[0_6px_16px_-6px_rgba(229,67,37,0.65)] transition-transform duration-200 group-hover:scale-[1.04]">
        <svg viewBox="0 0 40 40" className="h-6 w-6" fill="none" aria-hidden="true">
          <circle cx="20" cy="23" r="10.5" fill="#FFF4F1" />
          <path
            d="M20 11c-1.8-2.6-4.8-3.3-6.8-2.5 1.3 2.2 3.4 3.5 6.8 3.9 3.4-.4 5.5-1.7 6.8-3.9-2-.8-5-.1-6.8 2.5Z"
            fill="#1B8A4B"
          />
          <path d="M20 8.5v4" stroke="#146A39" strokeWidth="2.2" strokeLinecap="round" />
          <circle cx="16" cy="20.5" r="2" fill="#FFC9BA" />
        </svg>
      </span>
      {!compact && (
        <span className="flex flex-col leading-none">
          <span
            className={`font-display text-lg font-extrabold tracking-tight ${
              inverted ? 'text-white' : 'text-ink-950'
            }`}
          >
            Tomato<span className="text-tomato-500">.</span>live
          </span>
          <span
            className={`mt-0.5 text-[10px] font-semibold uppercase tracking-[0.14em] ${
              inverted ? 'text-white/60' : 'text-ink-400'
            }`}
          >
            Fresh • Local
          </span>
        </span>
      )}
    </Link>
  );
}
