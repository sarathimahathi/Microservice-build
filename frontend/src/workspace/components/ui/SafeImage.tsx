import { useEffect, useState, type ReactNode } from 'react';
import { cn } from '../../utils/cn';

interface SafeImageProps {
  src: string | null | undefined;
  alt: string;
  className?: string;
  wrapperClassName?: string;
  loading?: 'lazy' | 'eager';
  fallback?: ReactNode;
}

export function SafeImage({
  src,
  alt,
  className,
  wrapperClassName,
  loading = 'lazy',
  fallback,
}: SafeImageProps) {
  const [loadedSrc, setLoadedSrc] = useState<string | null>(null);
  const [failedSrc, setFailedSrc] = useState<string | null>(null);

  useEffect(() => {
    setFailedSrc(null);
  }, [src]);

  if (!src || failedSrc === src) {
    return (
      <div className={cn('cu-safe-img-fallback', wrapperClassName)}>
        {fallback ?? <span>Preview unavailable</span>}
      </div>
    );
  }

  const isLoaded = loadedSrc === src;

  return (
    <div className={cn('cu-safe-img-wrap', !isLoaded && 'is-loading', wrapperClassName)}>
      <img
        src={src}
        alt={alt}
        loading={loading}
        className={cn(className, 'cu-safe-img', isLoaded && 'is-loaded')}
        onLoad={() => setLoadedSrc(src)}
        onError={() => setFailedSrc(src)}
      />
    </div>
  );
}
