import { readFileSync } from 'node:fs';
import Ajv2020 from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';

const readJson = path => JSON.parse(readFileSync(path, 'utf8'));
const baseSchema = readJson(new URL('./catalog.schema.json', import.meta.url));

function buildSchemaForCatalog(catalog) {
  const schema = structuredClone(baseSchema);
  const ids = Object.keys(catalog?.dbmsRegistry ?? {});
  if (ids.length) schema.$defs.dbmsRef.enum = ids;
  else schema.$defs.dbmsRef = false;
  return schema;
}

function checkNamesAndTypes(nodes) {
  const errors = [];
  for (const [id, node] of Object.entries(nodes)) {
    const names = new Set([node.canonicalName.toLowerCase()]);
    for (const alias of node.aliases ?? []) {
      const key = alias.toLowerCase();
      if (names.has(key)) errors.push(`${id}: повтор имени или алиаса «${alias}»`);
      names.add(key);
    }
    for (const { name, type } of node.properties) {
      if (type.includes(':') && !type.startsWith(node.dbms + ':')) {
        errors.push(`${id}.${name}: ожидается префикс ${node.dbms}:`);
      }
    }
  }
  return errors;
}

const catalog = readJson(process.argv[2] ?? new URL('./catalog.example.json', import.meta.url));
const ajv = new Ajv2020({ allErrors: true, ownProperties: true });
addFormats(ajv);
const validate = ajv.compile(buildSchemaForCatalog(catalog));
const errors = validate(catalog)
  ? checkNamesAndTypes(catalog.nodes)
  : [ajv.errorsText(validate.errors, { separator: '\n' })];
if (errors.length) {
  console.error(errors.join('\n'));
  process.exitCode = 1;
} else {
  console.log(`OK: nodes=${Object.keys(catalog.nodes).length}`);
}
