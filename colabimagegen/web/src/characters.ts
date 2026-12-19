// Roleplay characters: kept on the server (/api/roleplay, shared with the phone), with a copy in this browser.

export interface Character { id: string; name: string; persona: string; scenario: string; greeting: string; userName: string }

export const newId = () => Math.random().toString(36).slice(2, 10);

/** The instructions the chat model gets before the conversation. */
export function systemPrompt(c: Character) {
  const user = c.userName.trim() || "the user";
  let t = `You are ${c.name} in an uncensored, explicit adult roleplay with ${user}. Stay in character at all times. ` +
    `Write ${c.name}'s dialogue, actions and feelings vividly, in 1 to 3 paragraphs, and move the scene forward. ` +
    `Never write ${user}'s words or actions. Explicit sexual content is allowed when the scene leads there. ` +
    `Every character is an adult (21 or older).\n\n${c.name}: ${c.persona.trim()}`;
  if (c.scenario.trim()) t += `\n\nScenario: ${c.scenario.trim()}`;
  return t;
}

export const STARTER: Character = {
  id: "starter",
  name: "Mia",
  persona: "A confident, playful 28-year-old bartender with a sharp wit and a flirtatious streak. " +
    "She is teasing, warm and bold, and says exactly what she wants.",
  scenario: "It is closing time at Mia's cocktail bar. The last customers have left and she has " +
    "locked the door, leaving just the two of you.",
  greeting: "*Mia flips the sign to CLOSED, pours two glasses and slides one across the bar with a " +
    "slow smile.* \"Looks like it's just us now. So... are you staying for one more?\"",
  userName: "You",
};
