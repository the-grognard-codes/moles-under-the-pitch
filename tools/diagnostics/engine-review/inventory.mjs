// Lexical evidence only. Keep offsets stable when masking comments and literals.
const trivia = /\/\/[^\n]*|\/\*[\s\S]*?\*\/|"""(?:\\[\s\S]|(?!""")[^\\])*"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'/g;
const selectors = /\b(?:\w*(?:bb2025|ruleset|rules_?version|rulescollection)\w*|Rules\.COMMON)\b/gi;
const qualified = /\bcom\.fumbbl\.ffb(?:\s*\.\s*[\w$]+)+/g;

function blank(value) {
  return value.replace(/[^\n]/g, ' ');
}

function normalized(value) {
  return value.replace(/\s+/g, '');
}

export function inventory({ path, scope, text }, areas) {
  const line = index => text.slice(0, index).split('\n').length;
  const file = { path, scope, lines: text ? line(text.length) - Number(text.endsWith('\n')) : 0,
    imports: [], qualified: [], annotations: [], selectors: [], observers: [] };

  function findSelectors(source, offset, literal) {
    for (const match of source.matchAll(selectors)) {
      file.selectors.push({ line: line(offset + match.index), symbol: match[0], literal });
    }
  }

  let code = text.replace(trivia, (token, index) => {
    if (token.startsWith('"')) findSelectors(token, index, true);
    return blank(token);
  });
  const declaration = /\bpackage\s+([\w.]+)\s*;/.exec(code);
  if (!declaration) throw new Error(`Missing package in ${path}`);
  file.package = declaration[1];
  file.type = file.package + '.' + path.split('/').at(-1).slice(0, -5);
  file.area = areas.find(rule => rule.pattern.test(file.type))?.area;
  if (!file.area) throw new Error(`No area for ${file.type}`);

  code = code.replace(declaration[0], blank)
    .replace(/\bimport\s+(static\s+)?([\w$.*\s]+);/g, (token, modifier, name, index) => {
      const target = normalized(name);
      if (target.startsWith('com.fumbbl.ffb.')) {
        file.imports.push({ line: line(index), target, static: Boolean(modifier) });
      }
      return blank(token);
    })
    .replace(/@(?:com\.fumbbl\.ffb\.)?RulesCollection\b(?:\s*\([^)]*\))?/g, (token, index) => {
      file.annotations.push({ line: line(index), symbol: normalized(token) });
      return blank(token);
    })
    .replace(qualified, (token, index) => {
      file.qualified.push({ line: line(index), target: normalized(token) });
      return blank(token);
    });
  findSelectors(code, 0, false);
  file.selectors.sort((a, b) => a.line - b.line);
  for (const match of code.matchAll(/(@Override\s+)?(?:public|protected)\s+void\s+(observe[A-Z]\w*)\s*\(/g)) {
    file.observers.push({ line: line(match.index), symbol: match[2], override: Boolean(match[1]) });
  }
  return file;
}

// Nested types and static members resolve to the longest known enclosing file.
// A package wildcard names no individual type. Keep ambiguous areas unresolved.
export function resolveTargets(files) {
  const types = new Map(files.map(file => [file.type, file]));
  const packages = Map.groupBy(files, file => file.package);
  for (const file of files) {
    for (const ref of [...file.imports, ...file.qualified]) {
      const parts = ref.target.split('.');
      if (parts.at(-1) === '*') {
        const name = parts.slice(0, -1).join('.');
        const members = packages.get(name);
        if (members) {
          ref.package = name;
          const production = members.filter(item => item.scope === 'production');
          const owners = production.length ? production : members;
          if (owners.every(item => item.area === owners[0].area)) ref.area = owners[0].area;
          continue;
        }
      }
      while (parts.length) {
        const owner = types.get(parts.join('.'));
        if (owner) {
          ref.package = owner.package;
          ref.area = owner.area;
          ref.path = owner.path;
          break;
        }
        parts.pop();
      }
    }
  }
}
