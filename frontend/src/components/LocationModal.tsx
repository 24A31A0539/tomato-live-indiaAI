import {
  AlertCircle,
  Check,
  Clock,
  Crosshair,
  Info,
  Loader2,
  MapPin,
  Trash2,
  X,
} from 'lucide-react';
import { useState } from 'react';
import type { SavedLocation } from '../types/api';
import { Button } from './ui/Button';
import { Input } from './ui/Input';

interface LocationModalProps {
  open: boolean;
  currentLocation: SavedLocation | null;
  recentLocations: SavedLocation[];
  onSelect: (location: SavedLocation) => void;
  onClearRecent: () => void;
  onClose: () => void;
}

interface AddressErrors {
  houseFlat?: string;
  areaLocality?: string;
  city?: string;
  postalCode?: string;
}

const HAS_LETTER = /[A-Za-z]/;
const VALID_POSTAL = /^[0-9A-Za-z][0-9A-Za-z\s-]{3,9}$/;

function validateStructuredAddress(fields: {
  houseFlat: string;
  streetLandmark: string;
  areaLocality: string;
  city: string;
  postalCode: string;
}): AddressErrors {
  const errors: AddressErrors = {};
  if (!fields.houseFlat.trim()) {
    errors.houseFlat = 'Enter a flat, house, or building number.';
  } else if (fields.houseFlat.trim().length < 2) {
    errors.houseFlat = 'Enter a complete house or building detail.';
  }

  if (!fields.areaLocality.trim()) {
    errors.areaLocality = 'Enter your neighbourhood or locality.';
  } else if (!HAS_LETTER.test(fields.areaLocality)) {
    errors.areaLocality = 'Locality must include a real area name, not just numbers.';
  } else if (fields.areaLocality.trim().length < 3) {
    errors.areaLocality = 'Locality name is too short.';
  }

  if (!fields.city.trim()) {
    errors.city = 'Enter your city.';
  } else if (!HAS_LETTER.test(fields.city) || fields.city.trim().length < 2) {
    errors.city = 'Enter a valid city name.';
  }

  if (!fields.postalCode.trim()) {
    errors.postalCode = 'Enter your postal / PIN code.';
  } else if (!VALID_POSTAL.test(fields.postalCode.trim())) {
    errors.postalCode = 'Enter a valid 4–10 character postal code.';
  }
  return errors;
}

export function LocationModal({
  open,
  currentLocation,
  recentLocations,
  onSelect,
  onClearRecent,
  onClose,
}: LocationModalProps) {
  const [label, setLabel] = useState<'Home' | 'Work' | 'Other'>('Home');
  const [houseFlat, setHouseFlat] = useState('');
  const [streetLandmark, setStreetLandmark] = useState('');
  const [areaLocality, setAreaLocality] = useState('');
  const [city, setCity] = useState('');
  const [postalCode, setPostalCode] = useState('');
  const [errors, setErrors] = useState<AddressErrors>({});

  const [gpsStatus, setGpsStatus] = useState<'idle' | 'loading' | 'error' | 'detected'>('idle');
  const [gpsMessage, setGpsMessage] = useState<string>('');
  const [gpsCoords, setGpsCoords] = useState<{ latitude: number; longitude: number } | null>(null);

  if (!open) return null;

  const handleDetectLocation = () => {
    if (!('geolocation' in navigator)) {
      setGpsStatus('error');
      setGpsMessage('Location detection is not supported by this browser. Please enter your address below.');
      return;
    }

    setGpsStatus('loading');
    setGpsMessage('Requesting your current location...');

    navigator.geolocation.getCurrentPosition(
      (position) => {
        const lat = Number(position.coords.latitude.toFixed(6));
        const lng = Number(position.coords.longitude.toFixed(6));
        setGpsCoords({ latitude: lat, longitude: lng });
        setGpsStatus('detected');
        setGpsMessage(
          `GPS coordinates captured (${lat.toFixed(4)}, ${lng.toFixed(4)}). Add your street and flat details below to save a complete address.`
        );
      },
      (err) => {
        setGpsStatus('error');
        if (err.code === err.PERMISSION_DENIED) {
          setGpsMessage(
            'Location permission was denied. Allow location access in your browser settings or enter your delivery address manually.'
          );
        } else if (err.code === err.POSITION_UNAVAILABLE) {
          setGpsMessage(
            'Your device could not determine a location right now. Please enter your address manually.'
          );
        } else if (err.code === err.TIMEOUT) {
          setGpsMessage(
            'Location request timed out. Please try again or enter your address manually.'
          );
        } else {
          setGpsMessage('Unable to detect your location. Please enter your address manually.');
        }
      },
      { enableHighAccuracy: true, timeout: 10_000, maximumAge: 60_000 }
    );
  };

  const handleSaveAddress = (event: React.FormEvent) => {
    event.preventDefault();
    const validation = validateStructuredAddress({
      houseFlat,
      streetLandmark,
      areaLocality,
      city,
      postalCode,
    });
    setErrors(validation);
    if (Object.keys(validation).length > 0) return;

    const cleanHouse = houseFlat.trim();
    const cleanStreet = streetLandmark.trim();
    const cleanArea = areaLocality.trim();
    const cleanCity = city.trim();
    const cleanPin = postalCode.trim().toUpperCase();

    const formattedFull = [cleanHouse, cleanStreet, cleanArea, `${cleanCity} ${cleanPin}`]
      .filter(Boolean)
      .join(', ');

    const saved: SavedLocation = {
      id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
      label,
      houseFlat: cleanHouse,
      streetLandmark: cleanStreet,
      areaLocality: cleanArea,
      city: cleanCity,
      postalCode: cleanPin,
      latitude: gpsCoords?.latitude ?? null,
      longitude: gpsCoords?.longitude ?? null,
      source: gpsCoords ? 'gps' : 'manual',
      formattedShort: `${cleanArea}, ${cleanCity}`,
      formattedFull,
    };

    onSelect(saved);
    setHouseFlat('');
    setStreetLandmark('');
    setAreaLocality('');
    setCity('');
    setPostalCode('');
    setErrors({});
    setGpsStatus('idle');
    setGpsCoords(null);
    onClose();
  };

  const handleSaveGpsOnly = () => {
    if (!gpsCoords) return;
    const saved: SavedLocation = {
      id: `gps-${Date.now()}`,
      label: 'Current Location',
      houseFlat: '',
      streetLandmark: '',
      areaLocality: 'Current GPS Location',
      city: `${gpsCoords.latitude.toFixed(4)}, ${gpsCoords.longitude.toFixed(4)}`,
      postalCode: '',
      latitude: gpsCoords.latitude,
      longitude: gpsCoords.longitude,
      source: 'gps',
      formattedShort: 'Current GPS Location',
      formattedFull: `Detected coordinates: ${gpsCoords.latitude.toFixed(5)}, ${gpsCoords.longitude.toFixed(5)}`,
    };
    onSelect(saved);
    onClose();
  };

  return (
    <div
      className="animate-fade-in fixed inset-0 z-50 flex items-end justify-center bg-ink-950/50 p-0 backdrop-blur-[2px] sm:items-center sm:p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="location-modal-title"
      onClick={onClose}
    >
      <div
        className="animate-fade-up max-h-[92vh] w-full max-w-lg overflow-y-auto rounded-t-3xl bg-white p-6 shadow-[var(--shadow-float)] sm:rounded-3xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-4">
          <div>
            <h2
              id="location-modal-title"
              className="font-display text-xl font-bold text-ink-950"
            >
              Set your delivery location
            </h2>
            <p className="mt-1 text-sm text-ink-500">
              Detect your current position or enter your street address.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close location selector"
            className="rounded-xl p-1.5 text-ink-400 transition hover:bg-cream-100 hover:text-ink-700"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Browser GPS detection */}
        <div className="mt-5 rounded-2xl border border-ink-200/80 bg-cream-50 p-4">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex items-center gap-3">
              <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-tomato-50 text-tomato-500">
                {gpsStatus === 'loading' ? (
                  <Loader2 className="h-5 w-5 animate-spin" />
                ) : (
                  <Crosshair className="h-5 w-5" />
                )}
              </span>
              <div>
                <p className="text-sm font-semibold text-ink-950">Use current location</p>
                <p className="text-xs text-ink-500">Uses your browser’s GPS permission</p>
              </div>
            </div>
            <Button
              size="sm"
              variant="outline"
              onClick={handleDetectLocation}
              isLoading={gpsStatus === 'loading'}
            >
              {gpsStatus === 'detected' ? 'Detect again' : 'Detect GPS'}
            </Button>
          </div>

          {gpsStatus === 'error' && (
            <div className="mt-3 flex items-start gap-2 rounded-xl border border-tomato-200 bg-tomato-50 px-3 py-2.5 text-xs leading-relaxed text-tomato-700">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span>{gpsMessage}</span>
            </div>
          )}

          {gpsStatus === 'detected' && gpsCoords && (
            <div className="mt-3 space-y-2.5 rounded-xl border border-herb-100 bg-herb-50 px-3.5 py-3 text-xs text-herb-700">
              <p className="leading-relaxed">{gpsMessage}</p>
              <Button size="sm" variant="secondary" onClick={handleSaveGpsOnly}>
                Use these coordinates now
              </Button>
            </div>
          )}
        </div>

        {/* Structured manual address form */}
        <form onSubmit={handleSaveAddress} noValidate className="mt-5 space-y-3.5">
          <div className="flex items-center justify-between">
            <p className="text-xs font-semibold uppercase tracking-wider text-ink-400">
              Enter address details
            </p>
            <div className="flex gap-1.5">
              {(['Home', 'Work', 'Other'] as const).map((option) => (
                <button
                  key={option}
                  type="button"
                  onClick={() => setLabel(option)}
                  className={`cursor-pointer rounded-full px-3 py-1 text-xs font-semibold transition ${
                    label === option
                      ? 'bg-ink-950 text-white'
                      : 'bg-cream-100 text-ink-600 hover:bg-cream-200'
                  }`}
                >
                  {option}
                </button>
              ))}
            </div>
          </div>

          <Input
            label="Flat / House / Building"
            name="houseFlat"
            placeholder="e.g. Flat 402, Sunshine Residency"
            value={houseFlat}
            onChange={(e) => {
              setHouseFlat(e.target.value);
              setErrors((prev) => ({ ...prev, houseFlat: undefined }));
            }}
            error={errors.houseFlat}
          />

          <Input
            label="Street / Landmark (optional)"
            name="streetLandmark"
            placeholder="e.g. Road No. 12, near City Park"
            value={streetLandmark}
            onChange={(e) => setStreetLandmark(e.target.value)}
          />

          <div className="grid gap-3.5 sm:grid-cols-2">
            <Input
              label="Area / Locality"
              name="areaLocality"
              placeholder="e.g. Banjara Hills"
              value={areaLocality}
              onChange={(e) => {
                setAreaLocality(e.target.value);
                setErrors((prev) => ({ ...prev, areaLocality: undefined }));
              }}
              error={errors.areaLocality}
            />
            <Input
              label="City"
              name="city"
              placeholder="e.g. Hyderabad"
              value={city}
              onChange={(e) => {
                setCity(e.target.value);
                setErrors((prev) => ({ ...prev, city: undefined }));
              }}
              error={errors.city}
            />
          </div>

          <Input
            label="Postal / PIN code"
            name="postalCode"
            placeholder="e.g. 500034"
            value={postalCode}
            onChange={(e) => {
              setPostalCode(e.target.value);
              setErrors((prev) => ({ ...prev, postalCode: undefined }));
            }}
            error={errors.postalCode}
          />

          <Button type="submit" className="w-full" size="md">
            Save this address
          </Button>
        </form>

        {/* Recent session locations */}
        {recentLocations.length > 0 && (
          <div className="mt-6 border-t border-cream-200 pt-5">
            <div className="flex items-center justify-between">
              <p className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-ink-400">
                <Clock className="h-3.5 w-3.5" />
                Recent this visit
              </p>
              <button
                type="button"
                onClick={onClearRecent}
                className="inline-flex cursor-pointer items-center gap-1 text-xs font-medium text-ink-400 hover:text-tomato-600"
              >
                <Trash2 className="h-3.5 w-3.5" />
                Clear
              </button>
            </div>
            <ul className="mt-2.5 divide-y divide-cream-100 rounded-2xl border border-ink-200/80">
              {recentLocations.map((loc) => {
                const isSelected = currentLocation?.id === loc.id;
                return (
                  <li key={loc.id}>
                    <button
                      type="button"
                      onClick={() => {
                        onSelect(loc);
                        onClose();
                      }}
                      className="flex w-full cursor-pointer items-start justify-between gap-3 px-4 py-3 text-left transition hover:bg-cream-50"
                    >
                      <span className="flex items-start gap-2.5">
                        <MapPin className="mt-0.5 h-4 w-4 shrink-0 text-tomato-500" />
                        <span>
                          <span className="block text-sm font-semibold text-ink-900">
                            {loc.label} · {loc.formattedShort}
                          </span>
                          <span className="mt-0.5 block text-xs text-ink-500">
                            {loc.formattedFull}
                          </span>
                        </span>
                      </span>
                      {isSelected && <Check className="mt-1 h-4 w-4 shrink-0 text-herb-600" />}
                    </button>
                  </li>
                );
              })}
            </ul>
          </div>
        )}

        <div className="mt-4 flex items-start gap-2 rounded-xl bg-cream-100 px-3.5 py-2.5 text-xs leading-relaxed text-ink-600">
          <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-ink-500" />
          <span>
            Live street-address autocomplete and distance-based restaurant filtering aren’t active
            yet — your saved address is kept for this visit while you browse all available kitchens.
          </span>
        </div>
      </div>
    </div>
  );
}
