import { ArrowRight, Eye, EyeOff, Lock, Mail } from 'lucide-react';
import { useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { login } from '../api/auth';
import heroSpreadImg from '../assets/hero-spread.jpg';
import { BrandLogo } from '../components/BrandLogo';
import { Button } from '../components/ui/Button';
import { Input } from '../components/ui/Input';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';
import { getPostLoginDestination } from '../lib/format';

export function LoginPage() {
  const { setSession } = useAuth();
  const { notify } = useToast();
  const navigate = useNavigate();
  const location = useLocation();
  const locationState = (location.state as { verifiedEmail?: string } | null) ?? null;

  const [email, setEmail] = useState(() => locationState?.verifiedEmail ?? '');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<{ email?: string; password?: string }>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const validate = () => {
    const errors: { email?: string; password?: string } = {};
    const trimmedEmail = email.trim();
    if (!trimmedEmail) errors.email = 'Please enter your email address.';
    else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmedEmail))
      errors.email = 'Please enter a valid email address.';
    if (!password) errors.password = 'Please enter your password.';
    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  };

  const handleSubmit = async (event: React.FormEvent) => {
    event.preventDefault();
    setFormError(null);
    if (!validate()) return;

    setSubmitting(true);
    try {
      const auth = await login({ email: email.trim().toLowerCase(), password });
      if (!auth.user.emailVerified || auth.user.status === 'PENDING_VERIFICATION') {
        try {
          window.sessionStorage.setItem('tomato_live_pending_verify_email', auth.user.email);
        } catch {
          // Ignore storage issues
        }
        notify(
          'info',
          'Email verification required',
          'Please verify your email with a 6-digit code before signing in.'
        );
        navigate('/verify-email', {
          replace: true,
          state: { email: auth.user.email },
        });
        return;
      }
      setSession(auth);
      notify('success', `Welcome back, ${auth.user.fullName}`);
      navigate(getPostLoginDestination(auth.user), { replace: true });
    } catch (err) {
      if (err instanceof ApiClientError) {
        if (err.details) {
          setFieldErrors({ email: err.details.email, password: err.details.password });
        }
        setFormError(err.message);
      } else {
        setFormError('Unable to sign in right now. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="mx-auto grid min-h-[calc(100vh-8rem)] max-w-6xl items-center gap-8 px-4 py-10 sm:px-6 lg:grid-cols-2 lg:px-8">
      <div className="relative hidden overflow-hidden rounded-[32px] bg-ink-950 shadow-[var(--shadow-float)] lg:flex lg:min-h-[540px] lg:flex-col lg:justify-between">
        <img
          src={heroSpreadImg}
          alt="Freshly plated dishes on a warm table"
          className="absolute inset-0 h-full w-full object-cover opacity-45"
        />
        <div className="absolute inset-0 bg-gradient-to-t from-ink-950 via-ink-950/65 to-ink-950/40" />
        <div className="relative p-10 text-white">
          <BrandLogo inverted />
        </div>
        <div className="relative p-10 text-white">
          <h1 className="font-display text-4xl font-extrabold leading-tight tracking-tight">
            Dinner is just a few taps away.
          </h1>
          <p className="mt-3 max-w-md text-sm leading-relaxed text-white/80">
            Sign in to explore local kitchens, save your partner applications, and switch between
            your customer and partner views effortlessly.
          </p>
        </div>
      </div>

      <div className="mx-auto w-full max-w-md">
        <div className="animate-fade-up rounded-3xl border border-ink-200/80 bg-white p-7 shadow-[var(--shadow-card)] sm:p-9">
          <div className="mb-7">
            <h2 className="font-display text-2xl font-extrabold tracking-tight text-ink-950 sm:text-3xl">
              Welcome back
            </h2>
            <p className="mt-1.5 text-sm text-ink-500">
              Log in with your email and password.
            </p>
          </div>

          {formError && (
            <StatusBanner tone="error" className="mb-5">
              {formError}
            </StatusBanner>
          )}

          <form onSubmit={handleSubmit} noValidate className="space-y-4">
            <Input
              label="Email address"
              name="email"
              type="email"
              autoComplete="email"
              placeholder="you@example.com"
              value={email}
              onChange={(e) => {
                setEmail(e.target.value);
                setFieldErrors((prev) => ({ ...prev, email: undefined }));
              }}
              error={fieldErrors.email}
              leftIcon={<Mail className="h-4 w-4" />}
            />

            <Input
              label="Password"
              name="password"
              type={showPassword ? 'text' : 'password'}
              autoComplete="current-password"
              placeholder="Enter your password"
              value={password}
              onChange={(e) => {
                setPassword(e.target.value);
                setFieldErrors((prev) => ({ ...prev, password: undefined }));
              }}
              error={fieldErrors.password}
              leftIcon={<Lock className="h-4 w-4" />}
              rightSlot={
                <button
                  type="button"
                  onClick={() => setShowPassword((prev) => !prev)}
                  aria-label={showPassword ? 'Hide password' : 'Show password'}
                  className="rounded-lg p-1.5 text-ink-400 transition hover:bg-cream-100 hover:text-ink-700"
                >
                  {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                </button>
              }
            />

            <Button
              type="submit"
              size="lg"
              className="mt-2 w-full"
              isLoading={submitting}
              rightIcon={<ArrowRight className="h-4 w-4" />}
            >
              Log in
            </Button>
          </form>

          <p className="mt-6 text-center text-sm text-ink-500">
            New to Tomato Live?{' '}
            <Link to="/signup" className="font-semibold text-tomato-600 hover:text-tomato-700">
              Create an account
            </Link>
          </p>
        </div>
      </div>
    </div>
  );
}
