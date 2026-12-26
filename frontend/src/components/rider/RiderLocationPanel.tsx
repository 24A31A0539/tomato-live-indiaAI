import { useMutation, useQueryClient } from '@tanstack/react-query';
import { LocateFixed, MapPin, Navigation, PowerOff, Radio } from 'lucide-react';
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { goRiderOffline, updateRiderLocation } from '../../api/rider';
import { useToast } from '../../context/ToastContext';
import { ApiClientError } from '../../lib/apiClient';
import { formatDateTime } from '../../lib/format';
import type { RiderProfileResponse } from '../../types/api';
import { Button } from '../ui/Button';
import { Input } from '../ui/Input';
import { StatusBanner } from '../ui/StatusBanner';

const HEARTBEAT_MS = 5_000;

interface RiderLocationPanelProps {
  riderId: string;
  profile: RiderProfileResponse;
}

function formatGeolocationError(err: GeolocationPositionError): string {
  switch (err.code) {
    case err.PERMISSION_DENIED:
      return 'Location permission denied. Allow browser location access or enter coordinates manually below.';
    case err.POSITION_UNAVAILABLE:
      return 'Location is currently unavailable from your device. Check GPS or network settings.';
    case err.TIMEOUT:
      return 'Location request timed out. Retrying on the next 5-second interval.';
    default:
      return err.message || 'Unable to read browser location.';
  }
}

function validateCoords(latText: string, lngText: string): { lat: number; lng: number } | string {
  const lat = Number(latText.trim());
  const lng = Number(lngText.trim());
  if (!latText.trim() || Number.isNaN(lat) || lat < -90 || lat > 90) {
    return 'Latitude must be between -90 and 90.';
  }
  if (!lngText.trim() || Number.isNaN(lng) || lng < -180 || lng > 180) {
    return 'Longitude must be between -180 and 180.';
  }
  return { lat, lng };
}

export function RiderLocationPanel({ riderId, profile }: RiderLocationPanelProps) {
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [latInput, setLatInput] = useState(() =>
    profile.lastLatitude !== null ? String(profile.lastLatitude) : ''
  );
  const [lngInput, setLngInput] = useState(() =>
    profile.lastLongitude !== null ? String(profile.lastLongitude) : ''
  );
  const [autoHeartbeat, setAutoHeartbeat] = useState(true);
  const [gpsPending, setGpsPending] = useState(false);
  const [locationError, setLocationError] = useState<string | null>(null);

  useEffect(() => {
    if (profile.lastLatitude !== null && !latInput) {
      setLatInput(String(profile.lastLatitude));
    }
    if (profile.lastLongitude !== null && !lngInput) {
      setLngInput(String(profile.lastLongitude));
    }
  }, [profile.lastLatitude, profile.lastLongitude, latInput, lngInput]);

  const locationMutation = useMutation({
    mutationFn: (coords: { lat: number; lng: number }) =>
      updateRiderLocation(riderId, {
        lat: coords.lat,
        lng: coords.lng,
        timestamp: new Date().toISOString(),
      }),
    onSuccess: (res, variables) => {
      setLocationError(null);
      setLatInput(String(res.lat ?? variables.lat));
      setLngInput(String(res.lng ?? variables.lng));
      queryClient.setQueryData<RiderProfileResponse>(['rider', 'profile', riderId], (prev) =>
        prev
          ? {
              ...prev,
              online: res.online,
              lastLocationAt: res.timestamp,
              lastLatitude: res.lat,
              lastLongitude: res.lng,
            }
          : prev
      );
      void queryClient.invalidateQueries({ queryKey: ['rider', 'profile', riderId] });
    },
    onError: (err) => {
      const msg =
        err instanceof ApiClientError
          ? err.message
          : 'Unable to send location update right now.';
      setLocationError(msg);
      notify('error', 'Location update failed', msg);
    },
  });

  const intervalRef = useRef<number | null>(null);

  const offlineMutation = useMutation({
    mutationFn: () => goRiderOffline(riderId),
    onMutate: () => {
      if (intervalRef.current !== null) {
        window.clearInterval(intervalRef.current);
        intervalRef.current = null;
      }
    },
    onSuccess: (updated) => {
      setLocationError(null);
      queryClient.setQueryData(['rider', 'profile', riderId], updated);
      void queryClient.invalidateQueries({ queryKey: ['rider', 'profile', riderId] });
      void queryClient.invalidateQueries({ queryKey: ['rider', 'offers', riderId] });
      notify(
        'info',
        'You are now offline',
        'New delivery offers are paused until you share a fresh location.'
      );
    },
    onError: (err) => {
      const msg =
        err instanceof ApiClientError ? err.message : 'Unable to switch offline right now.';
      setLocationError(msg);
      notify('error', 'Offline update failed', msg);
    },
  });

  const sendCoords = useCallback(
    (lat: number, lng: number, announce: boolean) => {
      locationMutation.mutate(
        { lat, lng },
        {
          onSuccess: (res) => {
            if (announce) {
              notify(
                'success',
                res.online ? 'Location synced — Online' : 'Location saved',
                `Coordinates (${Number(res.lat).toFixed(4)}, ${Number(res.lng).toFixed(4)}) updated.`
              );
            }
          },
        }
      );
    },
    [locationMutation, notify]
  );

  const handleUseBrowserGps = () => {
    setLocationError(null);
    if (!navigator.geolocation) {
      setLocationError('Browser geolocation is unavailable. Enter latitude and longitude manually.');
      return;
    }
    setGpsPending(true);
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        setGpsPending(false);
        const lat = Number(pos.coords.latitude.toFixed(6));
        const lng = Number(pos.coords.longitude.toFixed(6));
        setLatInput(String(lat));
        setLngInput(String(lng));
        sendCoords(lat, lng, true);
      },
      (err) => {
        setGpsPending(false);
        setLocationError(formatGeolocationError(err));
      },
      { enableHighAccuracy: true, timeout: 4500 }
    );
  };

  const handleManualSubmit = (e: FormEvent) => {
    e.preventDefault();
    setLocationError(null);
    const parsed = validateCoords(latInput, lngInput);
    if (typeof parsed === 'string') {
      setLocationError(parsed);
      return;
    }
    sendCoords(parsed.lat, parsed.lng, true);
  };

  // Keep mutation function & busy flag in refs so 10s profile refetches never reset the 5s GPS timer
  const mutateLocationRef = useRef(locationMutation.mutate);
  const isBusyRef = useRef(false);

  useEffect(() => {
    mutateLocationRef.current = locationMutation.mutate;
    isBusyRef.current = locationMutation.isPending || offlineMutation.isPending;
  });

  // Send actual browser GPS coordinates every 5 seconds while online (stops immediately on offline or unmount/logout)
  useEffect(() => {
    if (!profile.online || !autoHeartbeat) {
      if (intervalRef.current !== null) {
        window.clearInterval(intervalRef.current);
        intervalRef.current = null;
      }
      return;
    }

    if (!navigator.geolocation) {
      setLocationError('Browser geolocation is unavailable. Enter latitude and longitude manually.');
      return;
    }

    const id = window.setInterval(() => {
      if (isBusyRef.current) return;

      navigator.geolocation.getCurrentPosition(
        (pos) => {
          const lat = Number(pos.coords.latitude.toFixed(6));
          const lng = Number(pos.coords.longitude.toFixed(6));
          mutateLocationRef.current({ lat, lng });
        },
        (err) => {
          setLocationError(formatGeolocationError(err));
          if (err.code === err.PERMISSION_DENIED) {
            setAutoHeartbeat(false);
          }
        },
        { enableHighAccuracy: true, maximumAge: 4_000, timeout: 4_000 }
      );
    }, HEARTBEAT_MS);

    intervalRef.current = id;

    return () => {
      window.clearInterval(id);
      if (intervalRef.current === id) {
        intervalRef.current = null;
      }
    };
  }, [profile.online, autoHeartbeat]);

  return (
    <section className="rounded-3xl border border-ink-200/80 bg-white p-5 shadow-[var(--shadow-soft)] sm:p-6">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="font-display text-lg font-bold text-ink-950">
              Availability &amp; Live GPS
            </h2>
            <span
              className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                profile.online
                  ? 'bg-herb-50 text-herb-700'
                  : 'bg-cream-200 text-ink-700'
              }`}
            >
              <span
                className={`h-2 w-2 rounded-full ${
                  profile.online ? 'animate-pulse bg-herb-600' : 'bg-ink-400'
                }`}
              />
              {profile.online ? 'Online' : 'Offline'}
            </span>
          </div>
          <p className="mt-1 text-xs text-ink-500">
            {profile.online
              ? 'Sharing live GPS coordinates every 5 seconds keeps you visible for nearby dispatch offers (60s inactivity timeout).'
              : 'Send your current GPS location to go online and receive nearby delivery offers.'}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <Button
            size="sm"
            isLoading={gpsPending || locationMutation.isPending}
            leftIcon={<LocateFixed className="h-4 w-4" />}
            onClick={handleUseBrowserGps}
          >
            {profile.online ? 'Ping browser GPS' : 'Go online with GPS'}
          </Button>

          {profile.online && (
            <Button
              size="sm"
              variant="outline"
              isLoading={offlineMutation.isPending}
              leftIcon={<PowerOff className="h-4 w-4" />}
              onClick={() => offlineMutation.mutate()}
            >
              Go offline
            </Button>
          )}
        </div>
      </div>

      {locationError && (
        <StatusBanner tone="error" className="mt-4">
          {locationError}
        </StatusBanner>
      )}

      <div className="mt-5 grid gap-5 lg:grid-cols-2">
        {/* Authoritative backend location snapshot */}
        <div className="rounded-2xl border border-cream-200 bg-cream-50/70 p-4">
          <div className="flex items-center justify-between gap-2">
            <p className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-ink-400">
              <MapPin className="h-3.5 w-3.5" />
              Last reported coordinates
            </p>
            {profile.online && (
              <button
                type="button"
                onClick={() => setAutoHeartbeat((prev) => !prev)}
                className={`inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-[11px] font-semibold transition ${
                  autoHeartbeat
                    ? 'border-herb-200 bg-herb-50 text-herb-700'
                    : 'border-ink-200 bg-white text-ink-600'
                }`}
              >
                <Radio className="h-3 w-3" />
                {autoHeartbeat ? 'Auto-ping 5s on' : 'Auto-ping paused'}
              </button>
            )}
          </div>

          {profile.lastLatitude !== null && profile.lastLongitude !== null ? (
            <div className="mt-2.5 space-y-1">
              <p className="font-mono text-sm font-bold text-ink-950">
                {profile.lastLatitude.toFixed(6)}, {profile.lastLongitude.toFixed(6)}
              </p>
              <p className="text-xs text-ink-500">
                Updated {formatDateTime(profile.lastLocationAt)}
              </p>
            </div>
          ) : (
            <p className="mt-2.5 text-xs text-ink-500">
              No GPS location recorded yet. Share your browser location or enter coordinates.
            </p>
          )}
        </div>

        {/* Manual coordinates input for desktop/fallback */}
        <form
          onSubmit={handleManualSubmit}
          noValidate
          className="flex flex-col justify-between gap-3 rounded-2xl border border-cream-200 bg-white p-4"
        >
          <div className="grid grid-cols-2 gap-3">
            <Input
              label="Latitude"
              name="lat"
              inputMode="decimal"
              placeholder="17.385000"
              value={latInput}
              onChange={(e) => setLatInput(e.target.value)}
            />
            <Input
              label="Longitude"
              name="lng"
              inputMode="decimal"
              placeholder="78.486700"
              value={lngInput}
              onChange={(e) => setLngInput(e.target.value)}
            />
          </div>
          <div className="flex items-center justify-between gap-3">
            <span className="text-[11px] text-ink-400">
              Manual GPS update sets you online right away.
            </span>
            <Button
              type="submit"
              size="sm"
              variant="secondary"
              isLoading={locationMutation.isPending}
              leftIcon={<Navigation className="h-3.5 w-3.5" />}
            >
              Send coordinates
            </Button>
          </div>
        </form>
      </div>
    </section>
  );
}
