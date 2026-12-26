import { Loader2 } from 'lucide-react';
import type { ButtonHTMLAttributes, ReactNode } from 'react';

type Variant = 'primary' | 'secondary' | 'outline' | 'ghost' | 'danger';
type Size = 'sm' | 'md' | 'lg';

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: Variant;
  size?: Size;
  isLoading?: boolean;
  leftIcon?: ReactNode;
  rightIcon?: ReactNode;
}

const VARIANT_CLASSES: Record<Variant, string> = {
  primary:
    'bg-tomato-500 text-white shadow-[0_8px_20px_-8px_rgba(229,67,37,0.65)] hover:bg-tomato-600 active:bg-tomato-700 disabled:bg-tomato-300 disabled:shadow-none',
  secondary:
    'bg-ink-950 text-white hover:bg-ink-900 active:bg-ink-950 disabled:bg-ink-400',
  outline:
    'border border-ink-200 bg-white text-ink-900 hover:border-ink-400 hover:bg-cream-50 disabled:text-ink-400',
  ghost:
    'bg-transparent text-ink-700 hover:bg-cream-100 hover:text-ink-950 disabled:text-ink-400',
  danger:
    'border border-rose-200 bg-rose-50 text-rose-700 hover:bg-rose-100 disabled:opacity-60',
};

const SIZE_CLASSES: Record<Size, string> = {
  sm: 'h-9 px-3.5 text-sm rounded-xl gap-1.5',
  md: 'h-11 px-5 text-sm rounded-xl gap-2',
  lg: 'h-12 px-6 text-[15px] rounded-2xl gap-2.5',
};

export function Button({
  variant = 'primary',
  size = 'md',
  isLoading = false,
  leftIcon,
  rightIcon,
  className = '',
  disabled,
  children,
  type = 'button',
  ...rest
}: ButtonProps) {
  return (
    <button
      type={type}
      disabled={disabled || isLoading}
      className={`inline-flex cursor-pointer items-center justify-center font-semibold transition-all duration-150 focus:outline-none focus-visible:ring-2 focus-visible:ring-tomato-400 focus-visible:ring-offset-2 disabled:cursor-not-allowed ${VARIANT_CLASSES[variant]} ${SIZE_CLASSES[size]} ${className}`}
      {...rest}
    >
      {isLoading ? <Loader2 className="h-4 w-4 animate-spin" /> : leftIcon}
      <span>{children}</span>
      {!isLoading && rightIcon}
    </button>
  );
}
