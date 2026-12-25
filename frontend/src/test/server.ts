import { setupServer } from 'msw/node';
import { checkRequest, checkResponse } from './contract';

export const server = setupServer();

/**
 * Every request the screens send and every answer of the mock shop is held against the API
 * contract, so neither side can drift from it unnoticed.
 */
export const contractViolations: string[] = [];

server.events.on('request:start', async ({ request }) => {
  contractViolations.push(...(await checkRequest(request.clone())));
});

server.events.on('response:mocked', async ({ request, response }) => {
  contractViolations.push(...(await checkResponse(request, response.clone())));
});
