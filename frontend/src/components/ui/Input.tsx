import { forwardRef, type InputHTMLAttributes, type ReactNode } from 'react';

interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  label?: string;
  error?: string;
  hint?: string;
  leftIcon?: ReactNode;
  rightSlot?: ReactNode;
}

export const Input = forwardRef<HTMLInputElement, InputProps>(function Input(
  { label, error, hint, leftIcon, rightSlot, id, className = '', ...rest },
  ref
) {
  const inputId = id ?? rest.name;

  return (
    <div className="w-full">
      {label && (
        <label
          htmlFor={inputId}
          className="mb-1.5 block text-sm font-semibold text-ink-900"
        >
          {label}
        </label>
      )}
      <div className="relative flex items-center">
        {leftIcon && (
          <span className="pointer-events-none absolute left-3.5 text-ink-400">
            {leftIcon}
          </span>
        )}
        <input
          ref={ref}
          id={inputId}
          aria-invalid={Boolean(error)}
          className={`h-11 w-full rounded-xl border bg-white text-sm text-ink-950 placeholder:text-ink-400 transition-colors focus:outline-none focus:ring-2 focus:ring-tomato-500/20 ${
            error
              ? 'border-tomato-500 focus:border-tomato-600'
              : 'border-ink-200 hover:border-ink-400/70 focus:border-tomato-500'
          } ${leftIcon ? 'pl-10' : 'pl-3.5'} ${rightSlot ? 'pr-11' : 'pr-3.5'} ${className}`}
          {...rest}
        />
        {rightSlot && <span className="absolute right-2.5">{rightSlot}</span>}
      </div>
      {error ? (
        <p className="mt-1.5 text-xs font-medium text-tomato-600" role="alert">
          {error}
        </p>
      ) : hint ? (
        <p className="mt-1.5 text-xs text-ink-500">{hint}</p>
      ) : null}
    </div>
  );
});
