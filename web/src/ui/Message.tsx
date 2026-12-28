import type { ReactNode } from 'react';
import './Message.css';

/** Instead of a page that cannot be shown. */
export function Message({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="message">
      <h1>{title}</h1>
      {children}
    </div>
  );
}
