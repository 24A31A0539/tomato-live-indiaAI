import { apiRequest } from '../lib/apiClient';
import type {
  PageResponse,
  RestaurantMenuResponse,
  RestaurantResponse,
} from '../types/api';

export interface ListRestaurantsParams {
  q?: string;
  openOnly?: boolean;
  page?: number;
  size?: number;
}

export function listRestaurants(
  params: ListRestaurantsParams = {},
  signal?: AbortSignal
): Promise<PageResponse<RestaurantResponse>> {
  const search = new URLSearchParams();
  if (params.q && params.q.trim()) search.set('q', params.q.trim());
  if (params.openOnly) search.set('openOnly', 'true');
  search.set('page', String(params.page ?? 0));
  search.set('size', String(params.size ?? 12));

  return apiRequest<PageResponse<RestaurantResponse>>(
    `/api/restaurants?${search.toString()}`,
    { signal }
  );
}

export function getRestaurant(
  restaurantId: string,
  signal?: AbortSignal
): Promise<RestaurantResponse> {
  return apiRequest<RestaurantResponse>(`/api/restaurants/${encodeURIComponent(restaurantId)}`, {
    signal,
  });
}

export interface GetMenuParams {
  availableOnly?: boolean;
  vegOnly?: boolean;
  category?: string;
  q?: string;
}

export function getRestaurantMenu(
  restaurantId: string,
  params: GetMenuParams = {},
  signal?: AbortSignal
): Promise<RestaurantMenuResponse> {
  const search = new URLSearchParams();
  if (params.availableOnly) search.set('availableOnly', 'true');
  if (params.vegOnly) search.set('vegOnly', 'true');
  if (params.category && params.category.trim()) search.set('category', params.category.trim());
  if (params.q && params.q.trim()) search.set('q', params.q.trim());
  const query = search.toString();

  return apiRequest<RestaurantMenuResponse>(
    `/api/restaurants/${encodeURIComponent(restaurantId)}/menu${query ? `?${query}` : ''}`,
    { signal }
  );
}
