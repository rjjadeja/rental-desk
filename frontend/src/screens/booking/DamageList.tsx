import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { queries } from '../../api/queries';
import type { BookingDetail } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Money, UnitTag } from '../../components/domain';
import { Panel } from '../../components/ui';
import { formatDateTime } from '../../lib/dates';

export function DamageList({ booking }: { booking: BookingDetail }) {
  const { shop } = useSession();
  if (booking.damageReports.length === 0) return null;
  return (
    <Panel title="Damage">
      <ul className="damage-list">
        {booking.damageReports.map((report) => (
          <li key={report.id}>
            <div className="damage-head">
              <strong>{report.itemName}</strong>
              {report.unitTag && <UnitTag tag={report.unitTag} />}
              <span className="damage-charge">
                <Money amount={report.charge} />
              </span>
            </div>
            <p>{report.note}</p>
            {report.photos.length > 0 && (
              <div className="photos">
                {report.photos.map((photo, i) => (
                  <Photo
                    key={photo.id}
                    photoId={photo.id}
                    alt={`Damage of ${report.itemName}, photo ${i + 1}`}
                  />
                ))}
              </div>
            )}
            <p className="muted">
              {formatDateTime(report.createdAt, shop.timezone)}, {report.recordedBy}
            </p>
          </li>
        ))}
      </ul>
    </Panel>
  );
}

/** An image tag cannot send the access token, so the photo is fetched and shown from memory. */
function Photo({ photoId, alt }: { photoId: string; alt: string }) {
  const query = useQuery(queries.photo(photoId));
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    if (!query.data) return undefined;
    const objectUrl = URL.createObjectURL(query.data);
    setUrl(objectUrl);
    return () => {
      URL.revokeObjectURL(objectUrl);
    };
  }, [query.data]);
  if (query.isError) return <span className="photo photo-missing">Photo not available</span>;
  return url ? <img className="photo" src={url} alt={alt} /> : <span className="photo skeleton" />;
}
