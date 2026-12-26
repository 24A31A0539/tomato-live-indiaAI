import { ArrowRight, Bike, CheckCircle2, Clock, RefreshCw, ShieldCheck } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { listMyRiderApplications, submitRiderApplication } from '../api/partners';
import { Button } from '../components/ui/Button';
import { Input } from '../components/ui/Input';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';
import {
  formatApplicationStatus,
  formatShortDate,
  formatVehicleLabel,
} from '../lib/format';
import type { RiderApplicationResponse, VehicleType } from '../types/api';

const VEHICLE_OPTIONS: { value: VehicleType; label: string; note: string }[] = [
  { value: 'BICYCLE', label: 'Bicycle', note: 'No license or plate required' },
  { value: 'SCOOTER', label: 'Scooter', note: 'Vehicle number & license required' },
  { value: 'BIKE', label: 'Motorcycle', note: 'Vehicle number & license required' },
  { value: 'CAR', label: 'Car', note: 'Vehicle number & license required' },
];

function RiderStatusCard({ app }: { app: RiderApplicationResponse }) {
  const tone =
    app.status === 'APPROVED'
      ? 'bg-herb-50 text-herb-700 border-herb-100'
      : app.status === 'REJECTED'
        ? 'bg-tomato-50 text-tomato-700 border-tomato-200'
        : 'bg-saffron-50 text-amber-900 border-saffron-100';

  return (
    <div className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)]">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <p className="text-xs font-semibold uppercase tracking-wider text-ink-400">
            Submitted {formatShortDate(app.createdAt)}
          </p>
          <h3 className="mt-1 font-display text-xl font-bold text-ink-950">
            {formatVehicleLabel(app.vehicleType)} delivery partner
          </h3>
        </div>
        <span className={`rounded-full border px-3 py-1 text-xs font-bold ${tone}`}>
          {formatApplicationStatus(app.status)}
        </span>
      </div>

      {(app.vehicleNumber || app.licenseNumber) && (
        <div className="mt-3 flex flex-wrap gap-x-5 gap-y-1 text-xs text-ink-600">
          {app.vehicleNumber && <span>Vehicle: {app.vehicleNumber}</span>}
          {app.licenseNumber && <span>License: {app.licenseNumber}</span>}
        </div>
      )}

      {app.status === 'PENDING_APPROVAL' && (
        <StatusBanner tone="warning" className="mt-4">
          Your delivery partner application is under review. You’ll see your approval right here
          once reviewed — no need to apply again.
        </StatusBanner>
      )}

      {app.status === 'APPROVED' && (
        <StatusBanner tone="success" className="mt-4">
          Welcome to the fleet! Switch to your Delivery Partner view from the top menu anytime,
          while keeping your customer account intact.
        </StatusBanner>
      )}

      {app.status === 'REJECTED' && (
        <StatusBanner tone="error" title="Changes requested" className="mt-4">
          {app.rejectionReason || 'Please update your vehicle details and re-apply.'}
        </StatusBanner>
      )}
    </div>
  );
}

export function RiderApplicationPage() {
  const { user, isAuthenticated, refreshUser } = useAuth();
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [vehicleType, setVehicleType] = useState<VehicleType>('SCOOTER');
  const [vehicleNumber, setVehicleNumber] = useState('');
  const [licenseNumber, setLicenseNumber] = useState('');
  const [fieldErrors, setFieldErrors] = useState<{ vehicleNumber?: string; licenseNumber?: string }>(
    {}
  );
  const [formError, setFormError] = useState<string | null>(null);

  const appsQuery = useQuery({
    queryKey: ['my-rider-applications'],
    queryFn: ({ signal }) => listMyRiderApplications(signal),
    enabled: isAuthenticated,
  });

  const submitMutation = useMutation({
    mutationFn: submitRiderApplication,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['my-rider-applications'] });
      notify('success', 'Application submitted', 'Our team will review your rider details soon.');
      setVehicleNumber('');
      setLicenseNumber('');
      setFieldErrors({});
      setFormError(null);
    },
    onError: (err) => {
      if (err instanceof ApiClientError) {
        if (err.details) setFieldErrors(err.details);
        setFormError(err.message);
      } else {
        setFormError('Could not submit your application right now. Please try again.');
      }
    },
  });

  const apps = appsQuery.data ?? [];
  const hasPending = apps.some((app) => app.status === 'PENDING_APPROVAL');
  const isApproved = apps.some((app) => app.status === 'APPROVED') || Boolean(user?.riderId);
  const needsEmailVerification = Boolean(user && (!user.emailVerified || user.status !== 'ACTIVE'));
  const isSuspended = user?.status === 'SUSPENDED';
  const isMotorized = vehicleType !== 'BICYCLE';

  // Refresh /api/auth/me automatically when approval arrives so the new RIDER role appears immediately
  useEffect(() => {
    if (isAuthenticated && user && isApproved && !user.roles.includes('RIDER')) {
      void refreshUser();
    }
  }, [isAuthenticated, user, isApproved, refreshUser]);

  const handleSubmit = (event: React.FormEvent) => {
    event.preventDefault();
    setFormError(null);

    const errors: { vehicleNumber?: string; licenseNumber?: string } = {};
    if (isMotorized && !vehicleNumber.trim()) {
      errors.vehicleNumber = `Vehicle number is required for ${formatVehicleLabel(vehicleType)}.`;
    }
    if (isMotorized && !licenseNumber.trim()) {
      errors.licenseNumber = `Driving license number is required for ${formatVehicleLabel(vehicleType)}.`;
    }
    setFieldErrors(errors);
    if (Object.keys(errors).length > 0) return;

    submitMutation.mutate({
      vehicleType,
      vehicleNumber: vehicleNumber.trim() || undefined,
      licenseNumber: licenseNumber.trim() || undefined,
    });
  };

  return (
    <div className="mx-auto max-w-4xl px-4 py-10 sm:px-6 lg:px-8">
      <div className="rounded-3xl bg-ink-950 p-7 text-white shadow-[var(--shadow-card)] sm:p-10">
        <span className="inline-flex items-center gap-2 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-tomato-300">
          <Bike className="h-3.5 w-3.5" />
          Delivery Partnership
        </span>
        <h1 className="mt-4 font-display text-3xl font-extrabold tracking-tight sm:text-4xl">
          Deliver with Tomato Live
        </h1>
        <p className="mt-3 max-w-2xl text-sm leading-relaxed text-white/75 sm:text-base">
          Choose your vehicle, submit your details once, and start delivering across your city
          once approved — while keeping your customer account ready for ordering anytime.
        </p>
      </div>

      {!isAuthenticated ? (
        <div className="mt-8 rounded-3xl border border-ink-200 bg-white p-8 text-center shadow-[var(--shadow-soft)]">
          <h2 className="font-display text-xl font-bold text-ink-950">Sign in to apply</h2>
          <p className="mx-auto mt-2 max-w-md text-sm text-ink-500">
            Create a standard account first, verify your email, and submit your delivery partner
            application right here.
          </p>
          <div className="mt-6 flex flex-wrap justify-center gap-3">
            <Link to="/login">
              <Button variant="outline">Log in</Button>
            </Link>
            <Link to="/signup">
              <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Create account</Button>
            </Link>
          </div>
        </div>
      ) : (
        <div className="mt-8 space-y-6">
          {isSuspended && (
            <StatusBanner tone="error" title="Account suspended">
              This account is currently suspended and cannot submit partner applications.
            </StatusBanner>
          )}

          {!isSuspended && needsEmailVerification && (
            <StatusBanner tone="warning" title="Verify your email first">
              Please verify <strong>{user?.email}</strong> before applying as a delivery partner.{' '}
              <Link to="/verify-email" className="font-semibold underline underline-offset-2">
                Go to email verification
              </Link>
            </StatusBanner>
          )}

          {apps.length > 0 && (
            <section className="space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <h2 className="font-display text-xl font-bold text-ink-950">Your applications</h2>
                <div className="flex items-center gap-2">
                  <Button
                    size="sm"
                    variant="outline"
                    isLoading={appsQuery.isFetching}
                    leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
                    onClick={() => {
                      void appsQuery.refetch();
                      void refreshUser();
                    }}
                  >
                    Refresh status
                  </Button>
                  {isApproved && (
                    <Link to="/workspace/rider">
                      <Button size="sm" rightIcon={<ArrowRight className="h-3.5 w-3.5" />}>
                        Open Delivery Hub
                      </Button>
                    </Link>
                  )}
                </div>
              </div>
              {apps.map((app) => (
                <RiderStatusCard key={app.id} app={app} />
              ))}
            </section>
          )}

          {!isApproved && !hasPending && !isSuspended && !needsEmailVerification && (
            <form
              onSubmit={handleSubmit}
              noValidate
              className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-card)] sm:p-8"
            >
              <h2 className="font-display text-xl font-bold text-ink-950">
                {apps.some((a) => a.status === 'REJECTED')
                  ? 'Submit an updated application'
                  : 'Delivery partner application'}
              </h2>
              <p className="mt-1 text-sm text-ink-500">
                Select the vehicle you’ll use for deliveries.
              </p>

              {formError && (
                <StatusBanner tone="error" className="mt-5">
                  {formError}
                </StatusBanner>
              )}

              <div className="mt-5 grid gap-3 sm:grid-cols-2">
                {VEHICLE_OPTIONS.map((option) => {
                  const selected = vehicleType === option.value;
                  return (
                    <button
                      key={option.value}
                      type="button"
                      onClick={() => {
                        setVehicleType(option.value);
                        setFieldErrors({});
                      }}
                      className={`cursor-pointer rounded-2xl border p-4 text-left transition ${
                        selected
                          ? 'border-tomato-500 bg-tomato-50/70 ring-1 ring-tomato-500'
                          : 'border-ink-200 bg-white hover:border-tomato-200'
                      }`}
                    >
                      <p className="font-display text-sm font-bold text-ink-950">{option.label}</p>
                      <p className="mt-0.5 text-xs text-ink-500">{option.note}</p>
                    </button>
                  );
                })}
              </div>

              <div className="mt-5 grid gap-4 sm:grid-cols-2">
                <Input
                  label={isMotorized ? 'Vehicle number' : 'Vehicle number (optional)'}
                  name="vehicleNumber"
                  placeholder="e.g. TS09 AB 1234"
                  value={vehicleNumber}
                  onChange={(e) => {
                    setVehicleNumber(e.target.value);
                    setFieldErrors((prev) => ({ ...prev, vehicleNumber: undefined }));
                  }}
                  error={fieldErrors.vehicleNumber}
                />
                <Input
                  label={isMotorized ? 'Driving license number' : 'License number (optional)'}
                  name="licenseNumber"
                  placeholder="e.g. DL-2026-00412"
                  value={licenseNumber}
                  onChange={(e) => {
                    setLicenseNumber(e.target.value);
                    setFieldErrors((prev) => ({ ...prev, licenseNumber: undefined }));
                  }}
                  error={fieldErrors.licenseNumber}
                />
              </div>

              <Button
                type="submit"
                size="lg"
                className="mt-6 w-full"
                isLoading={submitMutation.isPending}
                leftIcon={<CheckCircle2 className="h-4 w-4" />}
              >
                Submit delivery application
              </Button>
            </form>
          )}

          <div className="grid gap-4 sm:grid-cols-3">
            {[
              {
                icon: Bike,
                title: 'Flexible vehicles',
                text: 'Deliver by bicycle, scooter, motorcycle, or car.',
              },
              {
                icon: ShieldCheck,
                title: 'Verified onboarding',
                text: 'Quick review keeps customers and partners safe.',
              },
              {
                icon: Clock,
                title: 'One account',
                text: 'Switch seamlessly between customer and rider views once approved.',
              },
            ].map((item) => {
              const Icon = item.icon;
              return (
                <div
                  key={item.title}
                  className="rounded-2xl border border-ink-200/80 bg-white p-5"
                >
                  <Icon className="h-5 w-5 text-tomato-500" />
                  <h3 className="mt-3 font-display text-sm font-bold text-ink-950">{item.title}</h3>
                  <p className="mt-1 text-xs leading-relaxed text-ink-500">{item.text}</p>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}
