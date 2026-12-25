import type { AvailabilityCalendar } from '../../api/types';

export type Block = AvailabilityCalendar['blocks'][number];

/** Puts blocks that overlap on different lanes, using as few lanes as possible. */
export function packLanes(blocks: Block[]): Block[][] {
  const lanes: Block[][] = [];
  for (const block of [...blocks].sort((a, b) => Date.parse(a.from) - Date.parse(b.from))) {
    const lane = lanes.find((l) => {
      const last = l.at(-1);
      return last !== undefined && Date.parse(last.to) <= Date.parse(block.from);
    });
    if (lane) lane.push(block);
    else lanes.push([block]);
  }
  return lanes;
}
