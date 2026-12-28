import type { ReactNode } from 'react';

const ID = /([A-Za-z0-9._]{1,8}-[A-Za-z0-9._]{1,8})/;

/** Keeps short IDs like K-07 on one line, because a browser may end a line after the hyphen. */
export const whole = (text: string): ReactNode =>
  text.split(ID).map((part, i) =>
    i % 2 === 1 ? (
      <span key={i} className="nowrap">
        {part}
      </span>
    ) : (
      part
    ),
  );
