import { ArrowRight, CheckCircle2, FileText, MapPin, RefreshCw, ShieldCheck, Store } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import {
  listMyRestaurantApplications,
  submitRestaurantApplication,
} from '../api/partners';
import { Button } from '../components/ui/Button';
import { Input } from '../components/ui/Input';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';
import { formatApplicationStatus, formatShortDate } from '../lib/format';
import type { RestaurantApplicationResponse } from '../types/api';

interface FormErrors {
  restaurantName?: string;
  addressLine?: string;
  latitude?: string;
  longitude?: string;
  contactPhone?: string;
  description?: string;
  businessLicenseRef?: string;
}

function ApplicationStatusCard({ app }: { app: RestaurantApplicationResponse }) {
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
            {app.restaurantName}
          </h3>
        </div>
        <span className={`rounded-full border px-3 py-1 text-xs font-bold ${tone}`}>
          {formatApplicationStatus(app.status)}
        </span>
      </div>

      <p className="mt-3 flex items-start gap-2 text-sm text-ink-600">
        <MapPin className="mt-0.5 h-4 w-4 shrink-0 text-tomato-500" />
        <span>{app.addressLine}</span>
      </p>

      {app.status === 'PENDING_APPROVAL' && (
        <StatusBanner tone="warning" className="mt-4">
          Our team is reviewing your kitchen details and documents. We’ll update this status once
          approved — you don’t need to submit another application.
        </StatusBanner>
      )}

      {app.status === 'APPROVED' && (
        <StatusBanner tone="success" className="mt-4">
          Congratulations! Your restaurant is approved and ready to appear on Tomato Live. Switch
          to your Restaurant Partner view from the top menu.
        </StatusBanner>
      )}

      {app.status === 'REJECTED' && (
        <StatusBanner tone="error" title="Changes requested" className="mt-4">
          {app.rejectionReason || 'Please review your details and submit an updated application.'}
        </StatusBanner>
      )}
    </div>
  );
}

export function RestaurantApplicationPage() {
  const { user, isAuthenticated, refreshUser } = useAuth();
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [restaurantName, setRestaurantName] = useState('');
  const [description, setDescription] = useState('');
  const [businessLicenseRef, setBusinessLicenseRef] = useState('');
  const [contactPhone, setContactPhone] = useState('');
  const [addressLine, setAddressLine] = useState('');
  const [latitude, setLatitude] = useState('');
  const [longitude, setLongitude] = useState('');
  const [gpsLoading, setGpsLoading] = useState(false);
  const [gpsError, setGpsError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<FormErrors>({});
  const [formError, setFormError] = useState<string | null>(null);

  const appsQuery = useQuery({
    queryKey: ['my-restaurant-applications'],
    queryFn: ({ signal }) => listMyRestaurantApplications(signal),
    enabled: isAuthenticated,
  });

  const submitMutation = useMutation({
    mutationFn: submitRestaurantApplication,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['my-restaurant-applications'] });
      notify('success', 'Application submitted', 'Our team will review your restaurant shortly.');
      setRestaurantName('');
      setDescription('');
      setBusinessLicenseRef('');
      setContactPhone('');
      setAddressLine('');
      setLatitude('');
      setLongitude('');
      setFieldErrors({});
      setFormError(null);
    },
    onError: (err) => {
      if (err instanceof ApiClientError) {
        if (err.details) setFieldErrors(err.details as FormErrors);
        setFormError(err.message);
      } else {
        setFormError('Could not submit your application right now. Please try again.');
      }
    },
  });

  const apps = appsQuery.data ?? [];
  const hasPending = apps.some((app) => app.status === 'PENDING_APPROVAL');
  const isApproved = apps.some((app) => app.status === 'APPROVED') || Boolean(user?.restaurantId);
  const needsEmailVerification = Boolean(user && (!user.emailVerified || user.status !== 'ACTIVE'));
  const isSuspended = user?.status === 'SUSPENDED';

  // Refresh /api/auth/me automatically when approval arrives so the new RESTAURANT role appears immediately
  useEffect(() => {
    if (isAuthenticated && user && isApproved && !user.roles.includes('RESTAURANT')) {
      void refreshUser();
    }
  }, [isAuthenticated, user, isApproved, refreshUser]);

  const handleUseGps = () => {
    if (!('geolocation' in navigator)) {
      setGpsError('Location detection is not supported in this browser.');
      return;
    }
    setGpsError(null);
    setGpsLoading(true);
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        setLatitude(pos.coords.latitude.toFixed(6));
        setLongitude(pos.coords.longitude.toFixed(6));
        setFieldErrors((prev) => ({ ...prev, latitude: undefined, longitude: undefined }));
        setGpsLoading(false);
      },
      (err) => {
        setGpsLoading(false);
        setGpsError(
          err.code === err.PERMISSION_DENIED
            ? 'Location access was denied. Please enter your kitchen coordinates manually.'
            : 'Unable to detect your location right now. Please enter coordinates manually.'
        );
      },
      { enableHighAccuracy: true, timeout: 10_000 }
    );
  };

  const validate = () => {
    const errors: FormErrors = {};
    if (!restaurantName.trim()) errors.restaurantName = 'Enter your restaurant name.';
    if (!addressLine.trim()) errors.addressLine = 'Enter the full kitchen address.';

    const lat = Number(latitude);
    if (!latitude.trim() || Number.isNaN(lat) || lat < -90 || lat > 90) {
      errors.latitude = 'Enter a valid latitude between -90 and 90.';
    }
    const lng = Number(longitude);
    if (!longitude.trim() || Number.isNaN(lng) || lng < -180 || lng > 180) {
      errors.longitude = 'Enter a valid longitude between -180 and 180.';
    }
    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  };

  const handleSubmit = (event: React.FormEvent) => {
    event.preventDefault();
    setFormError(null);
    if (!validate()) return;
    submitMutation.mutate({
      restaurantName: restaurantName.trim(),
      description: description.trim() || undefined,
      businessLicenseRef: businessLicenseRef.trim() || undefined,
      contactPhone: contactPhone.trim() || undefined,
      addressLine: addressLine.trim(),
      latitude: Number(latitude),
      longitude: Number(longitude),
    });
  };

  return (
    <div className="mx-auto max-w-4xl px-4 py-10 sm:px-6 lg:px-8">
      <div className="rounded-3xl bg-ink-950 p-7 text-white shadow-[var(--shadow-card)] sm:p-10">
        <span className="inline-flex items-center gap-2 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-tomato-300">
          <Store className="h-3.5 w-3.5" />
          Restaurant Partnership
        </span>
        <h1 className="mt-4 font-display text-3xl font-extrabold tracking-tight sm:text-4xl">
          Bring your kitchen to Tomato Live
        </h1>
        <p className="mt-3 max-w-2xl text-sm leading-relaxed text-white/75 sm:text-base">
          Share your restaurant details, kitchen address, and food-safety license reference. Our
          onboarding team reviews every application before your storefront goes live.
        </p>
      </div>

      {!isAuthenticated ? (
        <div className="mt-8 rounded-3xl border border-ink-200 bg-white p-8 text-center shadow-[var(--shadow-soft)]">
          <h2 className="font-display text-xl font-bold text-ink-950">Sign in to apply</h2>
          <p className="mx-auto mt-2 max-w-md text-sm text-ink-500">
            Start with a regular customer account — you can add your restaurant right after
            verifying your email.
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
              Please verify <strong>{user?.email}</strong> before submitting your restaurant
              application.{' '}
              <Link to="/verify-email" className="font-semibold underline underline-offset-2">
                Go to email verification
              </Link>
            </StatusBanner>
          )}

          {/* Existing applications */}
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
                    <Link to="/workspace/restaurant">
                      <Button size="sm" rightIcon={<ArrowRight className="h-3.5 w-3.5" />}>
                        Open Restaurant Hub
                      </Button>
                    </Link>
                  )}
                </div>
              </div>
              {apps.map((app) => (
                <ApplicationStatusCard key={app.id} app={app} />
              ))}
            </section>
          )}

          {/* Submission form */}
          {!isApproved && !hasPending && !isSuspended && !needsEmailVerification && (
            <form
              onSubmit={handleSubmit}
              noValidate
              className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-card)] sm:p-8"
            >
              <div className="mb-6 flex items-start gap-3">
                <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-tomato-50 text-tomato-500">
                  <FileText className="h-5 w-5" />
                </span>
                <div>
                  <h2 className="font-display text-xl font-bold text-ink-950">
                    {apps.some((a) => a.status === 'REJECTED')
                      ? 'Submit an updated application'
                      : 'Restaurant application form'}
                  </h2>
                  <p className="mt-0.5 text-sm text-ink-500">
                    Tell us about your kitchen so our review team can get you set up.
                  </p>
                </div>
              </div>

              {formError && (
                <StatusBanner tone="error" className="mb-5">
                  {formError}
                </StatusBanner>
              )}

              <div className="space-y-4">
                <Input
                  label="Restaurant name"
                  name="restaurantName"
                  placeholder="e.g. Saffron Hearth Kitchen"
                  value={restaurantName}
                  onChange={(e) => {
                    setRestaurantName(e.target.value);
                    setFieldErrors((prev) => ({ ...prev, restaurantName: undefined }));
                  }}
                  error={fieldErrors.restaurantName}
                />

                <div>
                  <label
                    htmlFor="description"
                    className="mb-1.5 block text-sm font-semibold text-ink-900"
                  >
                    Short description (optional)
                  </label>
                  <textarea
                    id="description"
                    rows={3}
                    maxLength={500}
                    placeholder="What makes your food special? Share your signature dishes or cooking style."
                    value={description}
                    onChange={(e) => setDescription(e.target.value)}
                    className="w-full rounded-xl border border-ink-200 bg-white px-3.5 py-2.5 text-sm text-ink-950 placeholder:text-ink-400 focus:border-tomato-500 focus:outline-none focus:ring-2 focus:ring-tomato-500/20"
                  />
                </div>

                <div className="grid gap-4 sm:grid-cols-2">
                  <Input
                    label="Business / food license ref (optional)"
                    name="businessLicenseRef"
                    placeholder="e.g. FSSAI-10023456"
                    value={businessLicenseRef}
                    onChange={(e) => setBusinessLicenseRef(e.target.value)}
                  />
                  <Input
                    label="Contact phone (optional)"
                    name="contactPhone"
                    type="tel"
                    placeholder="+91 98765 43210"
                    value={contactPhone}
                    onChange={(e) => setContactPhone(e.target.value)}
                  />
                </div>

                <Input
                  label="Full kitchen address"
                  name="addressLine"
                  placeholder="Shop 4, Road No. 12, Banjara Hills, Hyderabad"
                  value={addressLine}
                  onChange={(e) => {
                    setAddressLine(e.target.value);
                    setFieldErrors((prev) => ({ ...prev, addressLine: undefined }));
                  }}
                  error={fieldErrors.addressLine}
                />

                <div className="rounded-2xl border border-ink-200/80 bg-cream-50 p-4">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div>
                      <p className="text-sm font-semibold text-ink-900">Kitchen map coordinates</p>
                      <p className="text-xs text-ink-500">
                        Required so riders can navigate accurately to your pickup counter.
                      </p>
                    </div>
                    <Button
                      size="sm"
                      variant="outline"
                      isLoading={gpsLoading}
                      onClick={handleUseGps}
                    >
                      Use current GPS
                    </Button>
                  </div>
                  {gpsError && <p className="mt-2 text-xs text-tomato-600">{gpsError}</p>}
                  <div className="mt-3 grid gap-3 sm:grid-cols-2">
                    <Input
                      label="Latitude"
                      name="latitude"
                      placeholder="17.412600"
                      value={latitude}
                      onChange={(e) => {
                        setLatitude(e.target.value);
                        setFieldErrors((prev) => ({ ...prev, latitude: undefined }));
                      }}
                      error={fieldErrors.latitude}
                    />
                    <Input
                      label="Longitude"
                      name="longitude"
                      placeholder="78.448200"
                      value={longitude}
                      onChange={(e) => {
                        setLongitude(e.target.value);
                        setFieldErrors((prev) => ({ ...prev, longitude: undefined }));
                      }}
                      error={fieldErrors.longitude}
                    />
                  </div>
                </div>

                <Button
                  type="submit"
                  size="lg"
                  className="w-full"
                  isLoading={submitMutation.isPending}
                  leftIcon={<CheckCircle2 className="h-4 w-4" />}
                >
                  Submit restaurant application
                </Button>
              </div>
            </form>
          )}

          <div className="grid gap-4 sm:grid-cols-3">
            {[
              {
                icon: FileText,
                title: '1. Share details',
                text: 'Submit your kitchen info, address, and optional license reference.',
              },
              {
                icon: ShieldCheck,
                title: '2. Quick review',
                text: 'An administrator verifies your application before publishing your kitchen.',
              },
              {
                icon: Store,
                title: '3. Start serving',
                text: 'Once approved, your partner hub unlocks right inside this same account.',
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
