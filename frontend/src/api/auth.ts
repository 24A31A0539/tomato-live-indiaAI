import { apiRequest } from '../lib/apiClient';
import type {
  AuthResponse,
  ConfirmEmailVerificationRequest,
  EmailVerificationResponse,
  GenericMessageResponse,
  LoginRequest,
  RegisterCustomerRequest,
  ResendVerificationRequest,
  UserProfileResponse,
} from '../types/api';

export function registerCustomer(payload: RegisterCustomerRequest): Promise<AuthResponse> {
  return apiRequest<AuthResponse>('/api/auth/register', {
    method: 'POST',
    body: payload,
  });
}

export function login(payload: LoginRequest): Promise<AuthResponse> {
  return apiRequest<AuthResponse>('/api/auth/login', {
    method: 'POST',
    body: payload,
  });
}

export function fetchCurrentUser(signal?: AbortSignal): Promise<UserProfileResponse> {
  return apiRequest<UserProfileResponse>('/api/auth/me', {
    method: 'GET',
    auth: true,
    signal,
  });
}

export function resendVerificationEmail(
  payload: ResendVerificationRequest
): Promise<GenericMessageResponse> {
  return apiRequest<GenericMessageResponse>('/api/auth/verify-email/resend', {
    method: 'POST',
    body: payload,
  });
}

export function confirmEmailVerification(
  payload: ConfirmEmailVerificationRequest
): Promise<EmailVerificationResponse> {
  return apiRequest<EmailVerificationResponse>('/api/auth/verify-email/confirm', {
    method: 'POST',
    body: payload,
  });
}
