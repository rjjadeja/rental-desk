import { readFileSync } from 'node:fs';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import { parse } from 'yaml';

interface MediaTypes {
  content?: Record<string, { schema: object }>;
}

interface Operation {
  operationId: string;
  parameters?: { name?: string; in?: string; $ref?: string; required?: boolean }[];
  requestBody?: MediaTypes & { required?: boolean };
  responses: Record<string, MediaTypes>;
}

interface Document {
  paths: Record<string, Record<string, Operation>>;
  components: { parameters: Record<string, { name: string; in: string }>; schemas: object };
}

const document = parse(readFileSync('../docs/api/openapi.yaml', 'utf8')) as Document;
const ajv = new Ajv2020({ strict: false, allErrors: true });
addFormats(ajv);
ajv.addSchema({ $id: 'api', components: document.components });

const validators = new Map<object, ReturnType<typeof ajv.compile>>();

function check(schema: object, value: unknown, where: string): string[] {
  let validate = validators.get(schema);
  if (!validate) {
    const local = JSON.parse(
      JSON.stringify(schema).replaceAll('"#/components/', '"api#/components/'),
    ) as object;
    validate = ajv.compile(local);
    validators.set(schema, validate);
  }
  if (validate(value)) return [];
  return (validate.errors ?? []).map((e) => `${where}${e.instancePath}: ${e.message ?? ''}`);
}

function findOperation(request: Request): Operation | null {
  const { pathname } = new URL(request.url);
  const method = request.method.toLowerCase();
  const exact = document.paths[pathname]?.[method];
  if (exact) return exact;
  for (const [template, operations] of Object.entries(document.paths)) {
    const pattern = new RegExp(`^${template.replace(/\{[^}]+\}/g, '[^/]+')}$`);
    if (pattern.test(pathname) && operations[method]) return operations[method];
  }
  return null;
}

export async function checkRequest(request: Request): Promise<string[]> {
  const operation = findOperation(request);
  if (!operation) return [`${request.method} ${request.url} is not in the contract`];
  const where = `${operation.operationId} request`;
  const parameters = (operation.parameters ?? []).map((parameter) =>
    parameter.$ref
      ? document.components.parameters[parameter.$ref.split('/').at(-1) ?? '']
      : parameter,
  );
  const problems: string[] = [];
  for (const name of new URL(request.url).searchParams.keys()) {
    if (!parameters.some((p) => p?.in === 'query' && p.name === name)) {
      problems.push(`${where}: unknown query parameter ${name}`);
    }
  }
  const needsKey = parameters.some((p) => p?.name === 'Idempotency-Key');
  if (needsKey !== request.headers.has('Idempotency-Key')) {
    problems.push(`${where}: Idempotency-Key ${needsKey ? 'missing' : 'not expected'}`);
  }
  const schema = operation.requestBody?.content?.['application/json']?.schema;
  if (schema) problems.push(...check(schema, await request.json(), where));
  return problems;
}

export async function checkResponse(request: Request, response: Response): Promise<string[]> {
  const operation = findOperation(request);
  const type = response.headers.get('Content-Type') ?? '';
  if (!operation || !type.includes('json')) return [];
  const where = `${operation.operationId} ${response.status}`;
  const content = operation.responses[String(response.status)]?.content;
  if (!content) return [`${where}: status not in the contract`];
  const schema = content[type.split(';')[0] ?? '']?.schema;
  if (!schema) return [`${where}: ${type} not in the contract`];
  return check(schema, await response.json(), where);
}
