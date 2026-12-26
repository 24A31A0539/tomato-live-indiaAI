import { createContext, useContext, useState, type ReactNode } from 'react';
import type { SavedLocation } from '../types/api';
import { CartDrawer } from './CartDrawer';
import { Footer } from './Footer';
import { LocationModal } from './LocationModal';
import { Navbar } from './Navbar';

const LOCATION_STORAGE_KEY = 'tomato_live_selected_location';
const RECENT_LOCATIONS_KEY = 'tomato_live_recent_locations';

interface LocationContextValue {
  currentLocation: SavedLocation | null;
  openLocationModal: () => void;
}

const LocationContext = createContext<LocationContextValue>({
  currentLocation: null,
  openLocationModal: () => {},
});

export function useSelectedLocation(): LocationContextValue {
  return useContext(LocationContext);
}

function readStoredLocation(): SavedLocation | null {
  try {
    const raw = window.sessionStorage.getItem(LOCATION_STORAGE_KEY);
    return raw ? (JSON.parse(raw) as SavedLocation) : null;
  } catch {
    return null;
  }
}

function readRecentLocations(): SavedLocation[] {
  try {
    const raw = window.sessionStorage.getItem(RECENT_LOCATIONS_KEY);
    return raw ? (JSON.parse(raw) as SavedLocation[]) : [];
  } catch {
    return [];
  }
}

export function AppLayout({ children }: { children: ReactNode }) {
  const [currentLocation, setCurrentLocation] = useState<SavedLocation | null>(readStoredLocation);
  const [recentLocations, setRecentLocations] = useState<SavedLocation[]>(readRecentLocations);
  const [locationModalOpen, setLocationModalOpen] = useState(false);

  const handleSelectLocation = (location: SavedLocation) => {
    setCurrentLocation(location);
    const updatedRecent = [
      location,
      ...recentLocations.filter((item) => item.formattedFull !== location.formattedFull),
    ].slice(0, 4);
    setRecentLocations(updatedRecent);

    try {
      window.sessionStorage.setItem(LOCATION_STORAGE_KEY, JSON.stringify(location));
      window.sessionStorage.setItem(RECENT_LOCATIONS_KEY, JSON.stringify(updatedRecent));
    } catch {
      // Ignore storage errors
    }
  };

  const handleClearRecent = () => {
    setRecentLocations([]);
    try {
      window.sessionStorage.removeItem(RECENT_LOCATIONS_KEY);
    } catch {
      // Ignore
    }
  };

  const openLocationModal = () => setLocationModalOpen(true);

  return (
    <LocationContext.Provider value={{ currentLocation, openLocationModal }}>
      <div className="flex min-h-screen flex-col bg-cream-50">
        <Navbar
          currentLocation={currentLocation}
          onOpenLocationModal={openLocationModal}
        />
        <main className="flex-1">{children}</main>
        <Footer />
        <LocationModal
          open={locationModalOpen}
          currentLocation={currentLocation}
          recentLocations={recentLocations}
          onSelect={handleSelectLocation}
          onClearRecent={handleClearRecent}
          onClose={() => setLocationModalOpen(false)}
        />
        <CartDrawer />
      </div>
    </LocationContext.Provider>
  );
}
