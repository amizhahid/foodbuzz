// FoodBuzz — starter data & rendering

const TRENDING = [
  { emoji: "🍜", name: "Birria Noodles", description: "Cheesy, brothy birria meets instant ramen.", tag: "Viral" },
  { emoji: "🥪", name: "Chopped Italian Sandwich", description: "The chopped sub everyone is making at home.", tag: "Trending" },
  { emoji: "🍓", name: "Dubai Chocolate Strawberries", description: "Pistachio chocolate-covered strawberries.", tag: "Sweet Buzz" },
  { emoji: "🌮", name: "Smash Burger Tacos", description: "Crispy burger patties pressed into tortillas.", tag: "Fusion" },
];

const RECIPES = [
  { emoji: "🍝", name: "15-Minute Garlic Pasta", description: "Pantry staples, big flavour, zero fuss.", tag: "Weeknight" },
  { emoji: "🥗", name: "Crunchy Chickpea Salad", description: "Protein-packed, meal-prep friendly.", tag: "Healthy" },
  { emoji: "🍛", name: "One-Pot Coconut Curry", description: "Creamy, cozy, and endlessly adaptable.", tag: "Comfort" },
  { emoji: "🥞", name: "Fluffy Ricotta Pancakes", description: "Cloud-soft pancakes for slow mornings.", tag: "Brunch" },
];

function renderCards(containerId, items) {
  const container = document.getElementById(containerId);
  if (!container) return;
  container.innerHTML = items
    .map(
      (item) => `
      <article class="card">
        <span class="emoji" aria-hidden="true">${item.emoji}</span>
        <h3>${item.name}</h3>
        <p>${item.description}</p>
        <span class="tag">${item.tag}</span>
      </article>`
    )
    .join("");
}

renderCards("trending-grid", TRENDING);
renderCards("recipes-grid", RECIPES);
