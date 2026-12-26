import type {
  ApplicationStatus,
  OrderStatus,
  PaymentRecordStatus,
  PaymentStatus,
  RoleName,
  UserProfileResponse,
  VehicleType,
} from '../types/api';

export function formatMoney(amount: number, currency = 'INR'): string {
  const safeCurrency = currency && /^[A-Z]{3}$/.test(currency) ? currency : 'INR';
  try {
    return new Intl.NumberFormat('en-IN', {
      style: 'currency',
      currency: safeCurrency,
      minimumFractionDigits: amount % 1 === 0 ? 0 : 2,
      maximumFractionDigits: 2,
    }).format(amount);
  } catch {
    return `${safeCurrency} ${amount.toFixed(2)}`;
  }
}

export function isSafeImageUrl(url: string | null | undefined): url is string {
  if (!url) return false;
  const trimmed = url.trim();
  if (!trimmed) return false;
  if (trimmed.startsWith('/')) return !trimmed.startsWith('//');
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === 'https:' || parsed.protocol === 'http:';
  } catch {
    return false;
  }
}

export function maskEmail(email: string): string {
  const trimmed = email.trim();
  const atIndex = trimmed.indexOf('@');
  if (atIndex <= 0) return trimmed;
  const local = trimmed.slice(0, atIndex);
  const domain = trimmed.slice(atIndex);
  if (local.length === 1) return `*${domain}`;
  if (local.length === 2) return `${local[0]}*${domain}`;
  const visible = local.slice(0, 2);
  return `${visible}${'*'.repeat(Math.min(4, local.length - 2))}${domain}`;
}

export function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return 'TL';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
}

const ACCENT_SURFACES = [
  'from-tomato-100 via-tomato-50 to-saffron-50 text-tomato-700',
  'from-saffron-100 via-saffron-50 to-cream-100 text-amber-800',
  'from-herb-100 via-herb-50 to-cream-50 text-herb-700',
  'from-rose-100 via-tomato-50 to-cream-50 text-rose-800',
  'from-orange-100 via-amber-50 to-cream-50 text-orange-800',
];

export function getSurfaceTone(seed: string): string {
  let hash = 0;
  for (let i = 0; i < seed.length; i += 1) {
    hash = (hash * 31 + seed.charCodeAt(i)) | 0;
  }
  return ACCENT_SURFACES[Math.abs(hash) % ACCENT_SURFACES.length];
}

export function getPrimaryRole(roles: RoleName[]): RoleName {
  if (roles.includes('ADMIN')) return 'ADMIN';
  if (roles.includes('RESTAURANT')) return 'RESTAURANT';
  if (roles.includes('RIDER')) return 'RIDER';
  return 'CUSTOMER';
}

export function getRoleHomePath(role: RoleName): string {
  switch (role) {
    case 'ADMIN':
      return '/workspace/admin';
    case 'RESTAURANT':
      return '/workspace/restaurant';
    case 'RIDER':
      return '/workspace/rider';
    case 'CUSTOMER':
    default:
      return '/';
  }
}

export function getPostLoginDestination(user: UserProfileResponse): string {
  if (user.status === 'PENDING_VERIFICATION' && !user.emailVerified) {
    return '/verify-email';
  }
  return getRoleHomePath(getPrimaryRole(user.roles));
}

export function formatRoleLabel(role: RoleName): string {
  switch (role) {
    case 'ADMIN':
      return 'Admin';
    case 'RESTAURANT':
      return 'Restaurant Partner';
    case 'RIDER':
      return 'Delivery Partner';
    case 'CUSTOMER':
    default:
      return 'Customer';
  }
}

export function formatAccountStatus(status: UserProfileResponse['status']): string {
  switch (status) {
    case 'ACTIVE':
      return 'Active';
    case 'PENDING_VERIFICATION':
      return 'Awaiting email verification';
    case 'SUSPENDED':
      return 'Suspended';
  }
}

export function formatApplicationStatus(status: ApplicationStatus): string {
  switch (status) {
    case 'PENDING_APPROVAL':
      return 'Under review';
    case 'APPROVED':
      return 'Approved';
    case 'REJECTED':
      return 'Needs changes';
  }
}

export function formatVehicleLabel(vehicle: VehicleType): string {
  switch (vehicle) {
    case 'BICYCLE':
      return 'Bicycle';
    case 'BIKE':
      return 'Motorcycle';
    case 'SCOOTER':
      return 'Scooter';
    case 'CAR':
      return 'Car';
  }
}

export function formatShortDate(iso: string | null | undefined): string {
  if (!iso) return '';
  try {
    return new Intl.DateTimeFormat('en-IN', {
      day: 'numeric',
      month: 'short',
      year: 'numeric',
    }).format(new Date(iso));
  } catch {
    return '';
  }
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  try {
    return new Intl.DateTimeFormat('en-IN', {
      day: 'numeric',
      month: 'short',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    }).format(new Date(iso));
  } catch {
    return formatShortDate(iso);
  }
}

export function formatOrderStatus(status: OrderStatus): string {
  switch (status) {
    case 'PLACED':
      return 'Order placed';
    case 'ACCEPTED':
      return 'Preparing soon';
    case 'READY':
      return 'Ready for pickup';
    case 'PICKED_UP':
      return 'On the way';
    case 'DELIVERED':
      return 'Delivered';
  }
}

export function formatPaymentStatus(status: PaymentStatus): string {
  switch (status) {
    case 'PENDING':
      return 'Awaiting confirmation';
    case 'PAID':
      return 'Paid';
    case 'FAILED':
      return 'Payment failed';
  }
}

export function formatPaymentRecordStatus(status: PaymentRecordStatus): string {
  switch (status) {
    case 'PENDING':
      return 'Pending';
    case 'SUCCEEDED':
      return 'Succeeded';
    case 'FAILED':
      return 'Failed';
  }
}
