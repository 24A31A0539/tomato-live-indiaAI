export type RoleName = 'CUSTOMER' | 'RESTAURANT' | 'RIDER' | 'ADMIN';

export type UserStatus = 'PENDING_VERIFICATION' | 'ACTIVE' | 'SUSPENDED';

export interface UserProfileResponse {
  userId: string;
  email: string;
  fullName: string;
  phone: string | null;
  status: UserStatus;
  emailVerified: boolean;
  roles: RoleName[];
  customerId: string | null;
  restaurantId: string | null;
  riderId: string | null;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  user: UserProfileResponse;
}

export interface RegisterCustomerRequest {
  fullName: string;
  email: string;
  password: string;
  phone?: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface ResendVerificationRequest {
  email: string;
}

export interface ConfirmEmailVerificationRequest {
  email: string;
  otp: string;
}

export interface GenericMessageResponse {
  message: string;
}

export interface EmailVerificationResponse {
  verified: boolean;
  status: UserStatus;
  emailVerified: boolean;
  emailVerifiedAt: string | null;
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface RestaurantResponse {
  id: string;
  restaurantName: string;
  description: string | null;
  contactPhone: string | null;
  addressLine: string | null;
  latitude: number | null;
  longitude: number | null;
  open: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface MenuItemResponse {
  id: string;
  restaurantId: string;
  name: string;
  description: string | null;
  category: string | null;
  price: number;
  currency: string;
  imageUrl: string | null;
  isVeg: boolean;
  isAvailable: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface RestaurantMenuResponse {
  restaurant: RestaurantResponse;
  items: MenuItemResponse[];
}

export interface ApiErrorBody {
  timestamp?: string;
  status: number;
  error: string;
  code: string;
  message: string;
  path?: string;
  details?: Record<string, string>;
}

export type ApplicationStatus = 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED';

export type VehicleType = 'BICYCLE' | 'BIKE' | 'SCOOTER' | 'CAR';

export interface SubmitRestaurantApplicationRequest {
  restaurantName: string;
  description?: string;
  businessLicenseRef?: string;
  contactPhone?: string;
  addressLine: string;
  latitude: number;
  longitude: number;
}

export interface RestaurantApplicationResponse {
  id: string;
  userId: string;
  restaurantName: string;
  description: string | null;
  businessLicenseRef: string | null;
  contactPhone: string | null;
  addressLine: string;
  latitude: number;
  longitude: number;
  status: ApplicationStatus;
  rejectionReason: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface SubmitRiderApplicationRequest {
  vehicleType: VehicleType;
  vehicleNumber?: string;
  licenseNumber?: string;
}

export interface RiderApplicationResponse {
  id: string;
  userId: string;
  vehicleType: VehicleType;
  vehicleNumber: string | null;
  licenseNumber: string | null;
  status: ApplicationStatus;
  rejectionReason: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface AdminRestaurantApplicationResponse extends RestaurantApplicationResponse {
  applicantName: string;
  applicantEmail: string;
  applicantPhone: string | null;
}

export interface AdminRiderApplicationResponse extends RiderApplicationResponse {
  applicantName: string;
  applicantEmail: string;
  applicantPhone: string | null;
}

export interface ApproveRestaurantApplicationResponse {
  application: AdminRestaurantApplicationResponse;
  restaurantId: string;
}

export interface ApproveRiderApplicationResponse {
  application: AdminRiderApplicationResponse;
  riderId: string;
}

export interface RejectApplicationRequest {
  rejectionReason: string;
}

export interface SavedLocation {
  id: string;
  label: string;
  houseFlat: string;
  streetLandmark: string;
  areaLocality: string;
  city: string;
  postalCode: string;
  latitude: number | null;
  longitude: number | null;
  source: 'gps' | 'manual';
  formattedShort: string;
  formattedFull: string;
}

export type OrderStatus = 'PLACED' | 'ACCEPTED' | 'READY' | 'PICKED_UP' | 'DELIVERED';

export type PaymentStatus = 'PENDING' | 'PAID' | 'FAILED';

export type DispatchStatus = 'IDLE' | 'SEARCHING' | 'OFFERED' | 'ASSIGNED' | 'FAILED';

export type PaymentRecordStatus = 'PENDING' | 'SUCCEEDED' | 'FAILED';

export interface OrderItemInput {
  menuItemId: string;
  quantity: number;
}

export interface CreateOrderRequest {
  restaurantId: string;
  items: OrderItemInput[];
  deliveryAddress?: string;
  deliveryLatitude?: number;
  deliveryLongitude?: number;
}

export interface OrderItemResponse {
  id: string;
  menuItemId: string | null;
  itemName: string;
  unitPrice: number;
  quantity: number;
  lineTotal: number;
}

export interface OrderResponse {
  id: string;
  customerId: string;
  restaurantId: string;
  riderId: string | null;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  dispatchStatus: DispatchStatus;
  currency: string;
  totalAmount: number;
  deliveryAddress: string;
  deliveryLatitude: number | null;
  deliveryLongitude: number | null;
  items: OrderItemResponse[];
  createdAt: string;
  updatedAt: string;
}

export interface InitiatePaymentRequest {
  orderId: string;
}

export interface PaymentResponse {
  paymentId: string;
  orderId: string;
  attemptNumber: number;
  amount: number;
  currency: string;
  status: PaymentRecordStatus;
  provider: string;
  providerReference: string | null;
  paidAt: string | null;
  failedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface OrderPaymentsResponse {
  orderId: string;
  paymentStatus: PaymentStatus;
  attempts: PaymentResponse[];
}

// --- Live Order Tracking (SSE — exact snake_case backend payloads) ---

export interface EtaPayload {
  seconds: number;
  minutes: number;
  source: string;
  calculated_at: string;
}

export interface LocationPayload {
  lat: number;
  lng: number;
  timestamp: string | null;
  stale: boolean;
}

export interface RiderTrackingPayload {
  id: string;
  online: boolean;
  location: LocationPayload | null;
}

export interface TrackingRestaurantCoords {
  id: string;
  lat: number | null;
  lng: number | null;
}

export interface TrackingDeliveryCoords {
  lat: number;
  lng: number;
}

export interface TrackingSnapshotPayload {
  order_id: string;
  status: OrderStatus;
  payment_status: PaymentStatus;
  dispatch_status: DispatchStatus;
  updated_at: string;
  restaurant: TrackingRestaurantCoords | null;
  delivery: TrackingDeliveryCoords | null;
  rider: RiderTrackingPayload | null;
  eta: EtaPayload | null;
  replay_gap: boolean;
  degraded: boolean;
}

export interface TrackingStatusPayload {
  order_id: string;
  status: OrderStatus;
  payment_status: PaymentStatus;
  dispatch_status: DispatchStatus;
  eta: EtaPayload | null;
  timestamp: string;
}

export interface TrackingRiderAssignedPayload {
  order_id: string;
  dispatch_status: DispatchStatus;
  rider: RiderTrackingPayload | null;
  eta: EtaPayload | null;
  assigned_at: string;
}

export interface TrackingLocationPayload {
  order_id: string;
  rider_id: string;
  lat: number;
  lng: number;
  location_timestamp: string;
  online: boolean;
  eta: EtaPayload | null;
}

export interface TrackingRiderOfflinePayload {
  order_id: string;
  rider_id: string;
  online: boolean;
  location_stale: boolean;
  last_location_at: string | null;
  timestamp: string;
}

// --- Restaurant Partner Dashboard ---

export interface UpdateRestaurantProfileRequest {
  restaurantName: string;
  description?: string;
  contactPhone?: string;
  addressLine: string;
  latitude: number;
  longitude: number;
  open: boolean;
}

export interface UpdateRestaurantOpenRequest {
  open: boolean;
}

export interface MenuItemRequest {
  name: string;
  description?: string;
  category?: string;
  price: number;
  currency?: string;
  imageUrl?: string;
  isVeg?: boolean;
  isAvailable?: boolean;
}

export interface UpdateMenuItemAvailabilityRequest {
  isAvailable: boolean;
}

export type RestaurantOrderTargetStatus = 'ACCEPTED' | 'READY';

export interface UpdateOrderStatusRequest {
  status: OrderStatus;
}

// --- Rider Partner Dashboard ---

export interface RiderProfileResponse {
  riderId: string;
  vehicleType: VehicleType;
  vehicleNumber: string | null;
  online: boolean;
  lastLocationAt: string | null;
  lastLatitude: number | null;
  lastLongitude: number | null;
  maxCapacity: number;
  reservedCapacity: number;
  activeCapacity: number;
}

export interface UpdateRiderLocationRequest {
  lat: number;
  lng: number;
  timestamp?: string;
}

export interface RiderLocationResponse {
  rider_id: string;
  lat: number;
  lng: number;
  timestamp: string;
  online: boolean;
  accepted: boolean;
}

export interface RiderOfferEntry {
  offer_id: string;
  order_id: string;
}

export interface RiderOffersResponse {
  offers: RiderOfferEntry[];
}

export type DeliveryOfferStatus =
  | 'PENDING'
  | 'ACCEPTED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'CANCELLED';

export interface OfferActionResponse {
  offer_id: string;
  order_id: string;
  rider_id: string;
  status: DeliveryOfferStatus;
  responded_at: string | null;
}

export type RiderOrderTargetStatus = 'PICKED_UP' | 'DELIVERED';

export interface RiderOrderResponse {
  id: string;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  dispatchStatus: DispatchStatus;
  currency: string;
  totalAmount: number;
  restaurantName: string;
  restaurantAddress: string;
  restaurantLatitude: number | null;
  restaurantLongitude: number | null;
  deliveryAddress: string;
  deliveryLatitude: number | null;
  deliveryLongitude: number | null;
  items: OrderItemResponse[];
  createdAt: string;
  updatedAt: string;
}
