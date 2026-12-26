import {
  ArrowRight,
  CheckCircle2,
  Eye,
  EyeOff,
  Lock,
  Mail,
  Phone,
  User,
} from 'lucide-react';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { registerCustomer } from '../api/auth';
import partnerRestaurantImg from '../assets/partner-restaurant.jpg';
import { BrandLogo } from '../components/BrandLogo';
import { Button } from '../components/ui/Button';
import { Input } from '../components/ui/Input';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';

const PENDING_VERIFY_EMAIL_KEY = 'tomato_live_pending_verify_email';

interface FieldErrors {
  fullName?: string;
  email?: string;
  password?: string;
  phone?: string;
}

export function SignupPage() {
  const { notify } = useToast();
  const navigate = useNavigate();

  const [fullName, setFullName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [phone, setPhone] = useState('');
  const [showPassword, setShowPassword] = useState(false);

  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [duplicateEmail, setDuplicateEmail] = useState(false);
  const [submitting, setSubmitting] = useState(false);

  const validate = () => {
    const errors: FieldErrors = {};
    if (!fullName.trim()) errors.fullName = 'Full name is required.';
    else if (fullName.trim().length > 150) errors.fullName = 'Must be 150 characters or fewer.';

    const trimmedEmail = email.trim();
    if (!trimmedEmail) errors.email = 'Email address is required.';
    else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmedEmail))
      errors.email = 'Enter a valid email address.';

    if (!password) errors.password = 'Password is required.';
    else if (password.length < 8) errors.password = 'Use at least 8 characters.';
    else if (password.length > 128) errors.password = 'Must be 128 characters or fewer.';

    if (phone.trim().length > 30) errors.phone = 'Must be 30 characters or fewer.';

    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  };

  const handleSubmit = async (event: React.FormEvent) => {
    event.preventDefault();
    setFormError(null);
    setDuplicateEmail(false);
    if (!validate()) return;

    setSubmitting(true);
    try {
      const normalizedEmail = email.trim().toLowerCase();
      const auth = await registerCustomer({
        fullName: fullName.trim(),
        email: normalizedEmail,
        password,
        phone: phone.trim() ? phone.trim() : undefined,
      });
      // Never auto-authenticate unverified users; redirect to OTP verification first.
      try {
        window.sessionStorage.setItem(PENDING_VERIFY_EMAIL_KEY, auth.user.email);
      } catch {
        // Ignore storage quota issues
      }
      notify(
        'success',
        'Account created',
        'Enter the 6-digit verification code sent to your email.'
      );
      navigate('/verify-email', {
        replace: true,
        state: { email: auth.user.email, justRegistered: true },
      });
    } catch (err) {
      if (err instanceof ApiClientError) {
        if (err.details) {
          setFieldErrors({
            fullName: err.details.fullName,
            email: err.details.email,
            password: err.details.password,
            phone: err.details.phone,
          });
        }
        if (err.code === 'EMAIL_ALREADY_EXISTS' || err.status === 409) {
          setDuplicateEmail(true);
          setFieldErrors((prev) => ({
            ...prev,
            email: 'An account with this email already exists.',
          }));
          setFormError('An account with this email address is already registered.');
        } else if (err.code === 'VALIDATION_ERROR') {
          setFormError('Please review and fix the highlighted fields below.');
        } else if (err.code === 'SERVER_UNAVAILABLE' || err.code === 'NETWORK_ERROR') {
          setFormError(
            'Unable to connect to the Tomato Live server right now. Please try again in a moment.'
          );
        } else {
          setFormError(err.message);
        }
      } else {
        setFormError('Could not create your account right now. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="mx-auto grid min-h-[calc(100vh-8rem)] max-w-6xl items-center gap-8 px-4 py-10 sm:px-6 lg:grid-cols-2 lg:px-8">
      <div className="relative hidden overflow-hidden rounded-[32px] bg-ink-950 shadow-[var(--shadow-float)] lg:flex lg:min-h-[580px] lg:flex-col lg:justify-between">
        <img
          src={partnerRestaurantImg}
          alt="Chef preparing fresh food in a warm modern kitchen"
          className="absolute inset-0 h-full w-full object-cover opacity-40"
        />
        <div className="absolute inset-0 bg-gradient-to-t from-ink-950 via-ink-950/70 to-ink-950/45" />
        <div className="relative p-10 text-white">
          <BrandLogo inverted />
        </div>
        <div className="relative p-10 text-white">
          <h1 className="font-display text-4xl font-extrabold leading-tight tracking-tight">
            One account for every way you enjoy Tomato Live.
          </h1>
          <ul className="mt-6 space-y-2.5 text-sm text-white/85">
            {[
              'Browse local kitchens and fresh menus right away',
              'Apply anytime to list your restaurant',
              'Apply anytime to deliver with Tomato Live',
            ].map((point) => (
              <li key={point} className="flex items-start gap-2.5">
                <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-tomato-400" />
                <span>{point}</span>
              </li>
            ))}
          </ul>
        </div>
      </div>

      <div className="mx-auto w-full max-w-md">
        <div className="animate-fade-up rounded-3xl border border-ink-200/80 bg-white p-7 shadow-[var(--shadow-card)] sm:p-9">
          <div className="mb-7">
            <h2 className="font-display text-2xl font-extrabold tracking-tight text-ink-950 sm:text-3xl">
              Create your account
            </h2>
            <p className="mt-1.5 text-sm text-ink-500">
              Start as a customer. Want to cook or deliver? You can apply right inside your profile
              after signing up.
            </p>
          </div>

          {formError && (
            <StatusBanner tone="error" className="mb-5">
              <span>{formError}</span>
              {duplicateEmail && (
                <div className="mt-1.5">
                  <Link
                    to="/login"
                    className="font-semibold underline underline-offset-2 hover:text-tomato-900"
                  >
                    Log in with this email instead
                  </Link>
                </div>
              )}
            </StatusBanner>
          )}

          <form onSubmit={handleSubmit} noValidate className="space-y-4">
            <Input
              label="Full name"
              name="fullName"
              type="text"
              autoComplete="name"
              placeholder="Aarav Sharma"
              value={fullName}
              onChange={(e) => {
                setFullName(e.target.value);
                setFieldErrors((prev) => ({ ...prev, fullName: undefined }));
              }}
              error={fieldErrors.fullName}
              leftIcon={<User className="h-4 w-4" />}
            />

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
              autoComplete="new-password"
              placeholder="Minimum 8 characters"
              value={password}
              onChange={(e) => {
                setPassword(e.target.value);
                setFieldErrors((prev) => ({ ...prev, password: undefined }));
              }}
              error={fieldErrors.password}
              hint="Use at least 8 characters."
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

            <Input
              label="Phone number (optional)"
              name="phone"
              type="tel"
              autoComplete="tel"
              placeholder="+91 98765 43210"
              value={phone}
              onChange={(e) => {
                setPhone(e.target.value);
                setFieldErrors((prev) => ({ ...prev, phone: undefined }));
              }}
              error={fieldErrors.phone}
              leftIcon={<Phone className="h-4 w-4" />}
            />

            <Button
              type="submit"
              size="lg"
              className="mt-2 w-full"
              isLoading={submitting}
              rightIcon={<ArrowRight className="h-4 w-4" />}
            >
              Create account
            </Button>
          </form>

          <p className="mt-6 text-center text-sm text-ink-500">
            Already have an account?{' '}
            <Link to="/login" className="font-semibold text-tomato-600 hover:text-tomato-700">
              Log in
            </Link>
          </p>
        </div>
      </div>
    </div>
  );
}
