import { apiRequest } from '../lib/apiClient';
import type {
  RestaurantApplicationResponse,
  RiderApplicationResponse,
  SubmitRestaurantApplicationRequest,
  SubmitRiderApplicationRequest,
} from '../types/api';

export function submitRestaurantApplication(
  payload: SubmitRestaurantApplicationRequest
): Promise<RestaurantApplicationResponse> {
  return apiRequest<RestaurantApplicationResponse>('/api/applications/restaurant', {
    method: 'POST',
    auth: true,
    body: payload,
  });
}

export function listMyRestaurantApplications(
  signal?: AbortSignal
): Promise<RestaurantApplicationResponse[]> {
  return apiRequest<RestaurantApplicationResponse[]>('/api/applications/restaurant/me', {
    method: 'GET',
    auth: true,
    signal,
  });
}

export function submitRiderApplication(
  payload: SubmitRiderApplicationRequest
): Promise<RiderApplicationResponse> {
  return apiRequest<RiderApplicationResponse>('/api/applications/rider', {
    method: 'POST',
    auth: true,
    body: payload,
  });
}

export function listMyRiderApplications(
  signal?: AbortSignal
): Promise<RiderApplicationResponse[]> {
  return apiRequest<RiderApplicationResponse[]>('/api/applications/rider/me', {
    method: 'GET',
    auth: true,
    signal,
  });
}
