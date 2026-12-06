import { useState } from 'react';

export type ProductImagePreview = { url: string; altText: string };

export default function ProductArtwork({ className, image, lazy = false }: {
  className: string;
  image?: ProductImagePreview | null;
  lazy?: boolean;
}) {
  const [failedUrl, setFailedUrl] = useState<string>();
  return <div className={className}>
    {image && image.url !== failedUrl
      ? <img src={image.url} alt={image.altText} loading={lazy ? 'lazy' : undefined}
          onError={() => setFailedUrl(image.url)}/>
      : <span className="panel-illustration" aria-hidden="true"/>}
  </div>;
}
