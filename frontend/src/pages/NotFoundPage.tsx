import { ArrowLeft } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Button } from '../components/ui/Button';

export function NotFoundPage() {
  return (
    <div className="mx-auto max-w-lg px-4 py-24 text-center sm:px-6">
      <p className="font-display text-6xl font-extrabold text-tomato-500">404</p>
      <h1 className="mt-3 font-display text-2xl font-bold text-ink-950">Page not found</h1>
      <p className="mt-2 text-sm text-ink-500">
        The page you’re looking for doesn’t exist or may have moved.
      </p>
      <Link to="/" className="mt-6 inline-block">
        <Button leftIcon={<ArrowLeft className="h-4 w-4" />}>Back to home</Button>
      </Link>
    </div>
  );
}
