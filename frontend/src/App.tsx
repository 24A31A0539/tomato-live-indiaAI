import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { BrowserRouter, Route, Routes } from 'react-router-dom';
import { AppLayout } from './components/AppLayout';
import { AuthProvider } from './context/AuthContext';
import { CartProvider } from './context/CartContext';
import { ToastProvider } from './context/ToastContext';
import { AdminDashboardPage } from './pages/AdminDashboardPage';
import { CheckoutPage } from './pages/CheckoutPage';
import { HomePage } from './pages/HomePage';
import { LoginPage } from './pages/LoginPage';
import { NotFoundPage } from './pages/NotFoundPage';
import { OrderDetailPage } from './pages/OrderDetailPage';
import { OrdersPage } from './pages/OrdersPage';
import { PartnerHubPage } from './pages/PartnerHubPage';
import { ProfilePage } from './pages/ProfilePage';
import { RestaurantApplicationPage } from './pages/RestaurantApplicationPage';
import { RestaurantDashboardPage } from './pages/RestaurantDashboardPage';
import { RestaurantDetailPage } from './pages/RestaurantDetailPage';
import { RiderApplicationPage } from './pages/RiderApplicationPage';
import { RiderDashboardPage } from './pages/RiderDashboardPage';
import { SignupPage } from './pages/SignupPage';
import { VerifyEmailPage } from './pages/VerifyEmailPage';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <ToastProvider>
          <AuthProvider>
            <CartProvider>
              <AppLayout>
                <Routes>
                  <Route path="/" element={<HomePage />} />
                  <Route path="/restaurants/:restaurantId" element={<RestaurantDetailPage />} />
                  <Route path="/checkout" element={<CheckoutPage />} />
                  <Route path="/orders" element={<OrdersPage />} />
                  <Route path="/orders/:orderId" element={<OrderDetailPage />} />
                  <Route path="/login" element={<LoginPage />} />
                  <Route path="/signup" element={<SignupPage />} />
                  <Route path="/verify-email" element={<VerifyEmailPage />} />
                  <Route path="/profile" element={<ProfilePage />} />
                  <Route path="/partner" element={<PartnerHubPage />} />
                  <Route path="/partner/restaurant" element={<RestaurantApplicationPage />} />
                  <Route path="/partner/rider" element={<RiderApplicationPage />} />
                  <Route path="/workspace/restaurant" element={<RestaurantDashboardPage />} />
                  <Route path="/workspace/rider" element={<RiderDashboardPage />} />
                  <Route path="/workspace/admin" element={<AdminDashboardPage />} />
                  <Route path="*" element={<NotFoundPage />} />
                </Routes>
              </AppLayout>
            </CartProvider>
          </AuthProvider>
        </ToastProvider>
      </BrowserRouter>
    </QueryClientProvider>
  );
}

export default App;
