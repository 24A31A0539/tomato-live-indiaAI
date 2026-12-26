import { ArrowLeft, CheckCircle2, Mail, RefreshCw, ShieldCheck } from 'lucide-react';
import {
  useEffect,
  useMemo,
  useRef,
  useState,
  type ClipboardEvent,
  type FormEvent,
  type KeyboardEvent,
} from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { confirmEmailVerification, resendVerificationEmail } from '../api/auth';
import { Button } from '../components/ui/Button';
import { Input } from '../components/ui/Input';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';
import { maskEmail } from '../lib/format';

const PENDING_VERIFY_EMAIL_KEY = 'tomato_live_pending_verify_email';
const OTP_LENGTH = 6;
const RESEND_COOLDOWN_SECONDS = 60;

interface LocationState {
  email?: string;
  justRegistered?: boolean;
}

function readStoredPendingEmail(): string {
  try {
    return window.sessionStorage.getItem(PENDING_VERIFY_EMAIL_KEY) ?? '';
  } catch {
    return '';
  }
}

function writeStoredPendingEmail(email: string | null): void {
  try {
    if (email) {
      window.sessionStorage.setItem(PENDING_VERIFY_EMAIL_KEY, email);
    } else {
      window.sessionStorage.removeItem(PENDING_VERIFY_EMAIL_KEY);
    }
  } catch {
    // Ignore storage issues
  }
}

export function VerifyEmailPage() {
  const location = useLocation();
  const navigate = useNavigate();
  const { user, logout } = useAuth();
  const { notify } = useToast();

  const routeState = (location.state as LocationState | null) ?? null;

  const [emailInput, setEmailInput] = useState<string>(() => {
    const initial = routeState?.email || readStoredPendingEmail() || user?.email || '';
    return initial.trim().toLowerCase();
  });
  const [editingEmail, setEditingEmail] = useState<boolean>(() => {
    const initial = routeState?.email || readStoredPendingEmail() || user?.email || '';
    return !initial;
  });

  const [digits, setDigits] = useState<string[]>(() => Array(OTP_LENGTH).fill(''));
  const inputRefs = useRef<Array<HTMLInputElement | null>>([]);

  const [verifyLoading, setVerifyLoading] = useState(false);
  const [verifyError, setVerifyError] = useState<string | null>(null);
  const [verifiedSuccess, setVerifiedSuccess] = useState(false);

  const [resendCooldown, setResendCooldown] = useState<number>(() =>
    routeState?.justRegistered ? RESEND_COOLDOWN_SECONDS : 0
  );
  const [resendLoading, setResendLoading] = useState(false);
  const [resendFeedback, setResendFeedback] = useState<{
    tone: 'success' | 'error';
    message: string;
  } | null>(null);

  const normalizedEmail = emailInput.trim().toLowerCase();
  const masked = useMemo(() => (normalizedEmail ? maskEmail(normalizedEmail) : ''), [normalizedEmail]);
  const otpValue = digits.join('');

  useEffect(() => {
    if (normalizedEmail) {
      writeStoredPendingEmail(normalizedEmail);
    }
  }, [normalizedEmail]);

  useEffect(() => {
    if (resendCooldown <= 0) return;
    const timer = window.setInterval(() => {
      setResendCooldown((prev) => (prev <= 1 ? 0 : prev - 1));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [resendCooldown]);

  useEffect(() => {
    if (!verifiedSuccess) return;
    const timer = window.setTimeout(() => {
      navigate('/login', {
        replace: true,
        state: { verifiedEmail: normalizedEmail },
      });
    }, 1800);
    return () => window.clearTimeout(timer);
  }, [verifiedSuccess, navigate, normalizedEmail]);

  const handleDigitChange = (index: number, raw: string) => {
    const numeric = raw.replace(/\D/g, '');
    if (!numeric) {
      setDigits((prev) => {
        const next = [...prev];
        next[index] = '';
        return next;
      });
      setVerifyError(null);
      return;
    }

    if (numeric.length > 1) {
      const chars = numeric.slice(0, OTP_LENGTH).split('');
      setDigits((prev) => {
        const next = [...prev];
        for (let i = 0; i < chars.length && index + i < OTP_LENGTH; i += 1) {
          next[index + i] = chars[i];
        }
        return next;
      });
      const focusIdx = Math.min(OTP_LENGTH - 1, index + chars.length);
      inputRefs.current[focusIdx]?.focus();
      setVerifyError(null);
      return;
    }

    setDigits((prev) => {
      const next = [...prev];
      next[index] = numeric;
      return next;
    });
    setVerifyError(null);
    if (index < OTP_LENGTH - 1) {
      inputRefs.current[index + 1]?.focus();
    }
  };

  const handleKeyDown = (index: number, e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Backspace') {
      if (digits[index]) {
        setDigits((prev) => {
          const next = [...prev];
          next[index] = '';
          return next;
        });
      } else if (index > 0) {
        inputRefs.current[index - 1]?.focus();
        setDigits((prev) => {
          const next = [...prev];
          next[index - 1] = '';
          return next;
        });
      }
      setVerifyError(null);
    } else if (e.key === 'ArrowLeft' && index > 0) {
      inputRefs.current[index - 1]?.focus();
    } else if (e.key === 'ArrowRight' && index < OTP_LENGTH - 1) {
      inputRefs.current[index + 1]?.focus();
    }
  };

  const handlePaste = (e: ClipboardEvent<HTMLInputElement>) => {
    e.preventDefault();
    const pasted = e.clipboardData.getData('text').replace(/\D/g, '').slice(0, OTP_LENGTH);
    if (!pasted) return;
    const next = Array(OTP_LENGTH).fill('');
    for (let i = 0; i < pasted.length; i += 1) {
      next[i] = pasted[i];
    }
    setDigits(next);
    setVerifyError(null);
    const focusIdx = Math.min(OTP_LENGTH - 1, pasted.length - 1);
    inputRefs.current[Math.max(0, focusIdx)]?.focus();
  };

  const handleVerifySubmit = async (e: FormEvent) => {
    e.preventDefault();
    setVerifyError(null);

    if (!normalizedEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
      setEditingEmail(true);
      setVerifyError('Please enter your registered email address first.');
      return;
    }

    if (!/^\d{6}$/.test(otpValue)) {
      setVerifyError('Please enter all 6 digits of your verification code.');
      return;
    }

    setVerifyLoading(true);
    try {
      const res = await confirmEmailVerification({
        email: normalizedEmail,
        otp: otpValue,
      });
      if (res.verified && res.emailVerified) {
        writeStoredPendingEmail(null);
        // Ensure verified flow proceeds cleanly through Login -> Customer Dashboard
        if (user && !user.emailVerified) {
          logout();
        }
        setVerifiedSuccess(true);
        notify('success', 'Email verified successfully', 'Please log in to continue.');
      } else {
        setVerifyError('Verification could not be completed. Please try again.');
      }
    } catch (err) {
      if (err instanceof ApiClientError) {
        setVerifyError(err.message);
        if (err.code === 'OTP_EXPIRED' || err.code === 'OTP_MAX_ATTEMPTS_EXCEEDED') {
          setDigits(Array(OTP_LENGTH).fill(''));
        }
      } else {
        setVerifyError('Unable to verify the code right now. Please try again.');
      }
    } finally {
      setVerifyLoading(false);
    }
  };

  const handleResend = async () => {
    setResendFeedback(null);
    setVerifyError(null);
    if (!normalizedEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
      setEditingEmail(true);
      setResendFeedback({ tone: 'error', message: 'Enter a valid email address to send a code.' });
      return;
    }
    if (resendCooldown > 0 || resendLoading) return;

    setResendLoading(true);
    try {
      const res = await resendVerificationEmail({ email: normalizedEmail });
      setDigits(Array(OTP_LENGTH).fill(''));
      setResendCooldown(RESEND_COOLDOWN_SECONDS);
      setResendFeedback({ tone: 'success', message: res.message });
      inputRefs.current[0]?.focus();
    } catch (err) {
      setResendFeedback({
        tone: 'error',
        message:
          err instanceof ApiClientError
            ? err.message
            : 'Unable to send a verification code right now.',
      });
    } finally {
      setResendLoading(false);
    }
  };

  if (verifiedSuccess) {
    return (
      <div className="mx-auto max-w-lg px-4 py-14 sm:px-6">
        <div className="animate-fade-up rounded-3xl border border-ink-200/80 bg-white p-8 text-center shadow-[var(--shadow-card)] sm:p-10">
          <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-herb-50 text-herb-600">
            <CheckCircle2 className="h-9 w-9" />
          </div>
          <h1 className="mt-5 font-display text-2xl font-extrabold text-ink-950 sm:text-3xl">
            Email verified successfully
          </h1>
          <p className="mt-2.5 text-sm leading-relaxed text-ink-600">
            Your email <strong>{masked || normalizedEmail}</strong> is now confirmed. Redirecting
            you to log in...
          </p>
          <div className="mt-7">
            <Button
              size="lg"
              className="w-full sm:w-auto"
              onClick={() =>
                navigate('/login', {
                  replace: true,
                  state: { verifiedEmail: normalizedEmail },
                })
              }
            >
              Continue to log in
            </Button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-lg px-4 py-12 sm:px-6 sm:py-16">
      <div className="animate-fade-up rounded-3xl border border-ink-200/80 bg-white p-7 shadow-[var(--shadow-card)] sm:p-10">
        <div className="text-center">
          <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
            <ShieldCheck className="h-8 w-8" />
          </div>
          <h1 className="mt-5 font-display text-2xl font-extrabold tracking-tight text-ink-950 sm:text-3xl">
            Enter verification code
          </h1>
          {!editingEmail && masked ? (
            <p className="mt-2 text-sm leading-relaxed text-ink-600">
              We sent a 6-digit verification code to <strong className="text-ink-950">{masked}</strong>.
              It expires in 5 minutes.{' '}
              <button
                type="button"
                onClick={() => setEditingEmail(true)}
                className="cursor-pointer font-semibold text-tomato-600 hover:text-tomato-700"
              >
                Change email
              </button>
            </p>
          ) : (
            <p className="mt-2 text-sm leading-relaxed text-ink-600">
              Enter your account email and the 6-digit verification code sent to your inbox.
            </p>
          )}
        </div>

        <form onSubmit={handleVerifySubmit} noValidate className="mt-6 space-y-5">
          {editingEmail && (
            <Input
              label="Account email"
              name="email"
              type="email"
              autoComplete="email"
              placeholder="you@example.com"
              value={emailInput}
              onChange={(e) => {
                setEmailInput(e.target.value);
                setVerifyError(null);
              }}
              leftIcon={<Mail className="h-4 w-4" />}
              rightSlot={
                masked ? (
                  <button
                    type="button"
                    onClick={() => setEditingEmail(false)}
                    className="cursor-pointer text-xs font-semibold text-tomato-600 hover:text-tomato-700"
                  >
                    Done
                  </button>
                ) : undefined
              }
            />
          )}

          <div>
            <label
              htmlFor="otp-digit-0"
              className="mb-2.5 block text-center text-xs font-bold uppercase tracking-wider text-ink-500"
            >
              6-digit verification code
            </label>
            <div className="grid grid-cols-6 gap-2 sm:gap-3" role="group" aria-label="6-digit OTP">
              {digits.map((digit, idx) => (
                <input
                  key={idx}
                  id={`otp-digit-${idx}`}
                  ref={(el) => {
                    inputRefs.current[idx] = el;
                  }}
                  type="text"
                  inputMode="numeric"
                  autoComplete={idx === 0 ? 'one-time-code' : 'off'}
                  maxLength={OTP_LENGTH}
                  aria-label={`Verification code digit ${idx + 1}`}
                  value={digit}
                  onChange={(e) => handleDigitChange(idx, e.target.value)}
                  onKeyDown={(e) => handleKeyDown(idx, e)}
                  onPaste={handlePaste}
                  disabled={verifyLoading}
                  className={`h-13 w-full rounded-2xl border bg-cream-50/60 text-center font-mono text-xl font-extrabold text-ink-950 transition focus:bg-white focus:outline-none focus:ring-2 focus:ring-tomato-500/25 sm:h-14 sm:text-2xl ${
                    verifyError
                      ? 'border-tomato-500 focus:border-tomato-600'
                      : 'border-ink-200 hover:border-ink-400 focus:border-tomato-500'
                  }`}
                />
              ))}
            </div>
          </div>

          {verifyError && (
            <StatusBanner tone="error" title="Verification failed">
              {verifyError}
            </StatusBanner>
          )}

          {resendFeedback && (
            <StatusBanner tone={resendFeedback.tone === 'success' ? 'success' : 'error'}>
              {resendFeedback.message}
            </StatusBanner>
          )}

          <Button
            type="submit"
            size="lg"
            className="w-full"
            isLoading={verifyLoading}
            disabled={verifyLoading || otpValue.length !== OTP_LENGTH}
          >
            Verify
          </Button>
        </form>

        <div className="mt-6 flex flex-col items-center gap-3 border-t border-cream-200 pt-5 text-center">
          <Button
            type="button"
            variant="outline"
            size="sm"
            isLoading={resendLoading}
            disabled={resendCooldown > 0 || resendLoading}
            onClick={handleResend}
            leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          >
            {resendCooldown > 0 ? `Resend code in ${resendCooldown}s` : 'Resend verification code'}
          </Button>

          <p className="text-xs text-ink-500">
            Check your spam or junk folder if the code does not arrive within a minute.
          </p>

          <Link
            to="/login"
            className="mt-1 inline-flex items-center gap-1.5 text-sm font-semibold text-tomato-600 hover:text-tomato-700"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            Return to log in
          </Link>
        </div>
      </div>
    </div>
  );
}
