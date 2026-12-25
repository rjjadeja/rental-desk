import type { ReactNode } from 'react';

/**
 * Line drawings for the usual things a shop rents out, chosen by the name of the item. The
 * catalogue has no photos, and a drawing never pretends to be one.
 */
const DRAWINGS: [RegExp, ReactNode][] = [
  [
    /lens/i,
    <>
      <path className="fill" d="M30 24h52l8 8v32l-8 8H30z" />
      <path d="M30 24h52l8 8v32l-8 8H30zM42 24v48M54 24v48M70 24v48M90 34c8 4 8 24 0 28" />
    </>,
  ],
  [
    /camera|camcorder/i,
    <>
      <path className="fill" d="M22 32h18l6-10h28l6 10h18v42H22z" />
      <path d="M22 32h18l6-10h28l6 10h18v42H22z" />
      <circle className="paper" cx="60" cy="52" r="15" />
      <circle cx="60" cy="52" r="8" />
      <path d="M84 41h7" />
    </>,
  ],
  [
    /speaker|sound|audio monitor/i,
    <>
      <path className="fill" d="M40 12h40v58H40z" />
      <path d="M40 12h40v58H40zM60 70v14M44 84h32" />
      <circle className="paper" cx="60" cy="50" r="13" />
      <circle cx="60" cy="50" r="4" />
      <circle className="paper" cx="60" cy="25" r="6" />
    </>,
  ],
  [
    /mixer|console/i,
    <>
      <path className="fill" d="M18 28h84l6 48H12z" />
      <path d="M18 28h84l6 48H12zM30 40v26M44 40v26M58 40v26M72 40v26M86 40v26" />
      <path className="thick" d="M27 46h6M41 58h6M55 50h6M69 62h6M83 44h6" />
    </>,
  ],
  [
    /microphone|\bmic\b/i,
    <>
      <circle className="fill" cx="44" cy="32" r="15" />
      <path d="M54 43l34 34-7 7-34-34M33 22l22 22M30 33l14 14M43 18l15 15" />
      <circle cx="44" cy="32" r="15" />
    </>,
  ],
  [
    /par|stage|spot/i,
    <>
      <path className="fill" d="M42 26l30-10 12 34-30 10z" />
      <path d="M42 26l30-10 12 34-30 10zM36 20v28l18 24M36 20h28M54 60l-9 24M84 50l12 16M76 54l4 22" />
    </>,
  ],
  [
    /light|led|lamp/i,
    <>
      <path className="fill" d="M34 12h52v40H34z" />
      <path d="M34 12h52v40H34zM46 12v40M34 32h52M74 12v40M60 52v20M60 66L42 84M60 66l18 18" />
    </>,
  ],
  [
    /chair|seat|stool/i,
    <>
      <path className="fill" d="M42 10h30v32H42zM40 48h36v8H40z" />
      <path d="M42 10h30v32H42zM40 48h36v8H40zM46 42v6M68 42v6M43 56v28M73 56v28M43 70h30" />
    </>,
  ],
  [
    /table|desk/i,
    <>
      <path className="fill" d="M12 32h96v9H12z" />
      <path d="M12 32h96v9H12zM26 41l14 42M40 41L26 83M80 41l14 42M94 41L80 83" />
    </>,
  ],
];

const CRATE = (
  <>
    <path className="fill" d="M24 28h72v48H24z" />
    <path d="M24 28h72v48H24zM24 44h72M24 60h72M50 36h20M40 28v48M80 28v48" />
  </>
);

export function ItemPicture({ name }: { name: string }) {
  const drawing = DRAWINGS.find(([pattern]) => pattern.test(name))?.[1] ?? CRATE;
  return (
    <svg className="item-picture" viewBox="0 0 120 96" aria-hidden="true">
      {drawing}
    </svg>
  );
}
