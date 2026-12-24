const paths = {
  person:"M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a8 6 0 0 1 16 0v2Z",
  wallet:"M20 9V7H5a2 2 0 0 1 0-4h13v4M3 5v14a2 2 0 0 0 2 2h15v-5M21 10h-5a3 3 0 0 0 0 6h5ZM16 13h.1",
  orders:"M5 3h14v19l-3-2-4 2-4-2-3 2ZM9 8h6m-6 4h6m-6 4h3",
  bell:"M3 18h18l-2-4V9a7 7 0 1 0-14 0v5ZM10 21q2 2 4 0",
  chat:"M4 3h16a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-9l-6 4v-4H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2ZM7 9h10m-10 4h6",
  cart:"M2 3h3l3 12h11l3-9H6M10 20a1 1 0 1 1-2 0 1 1 0 1 1 2 0Zm10 0a1 1 0 1 1-2 0 1 1 0 1 1 2 0Z",
  pin: "M20 10c0 6-8 12-8 12S4 16 4 10a8 8 0 1 1 16 0ZM15 10a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z",
  food: "M4 3v6a3 3 0 0 0 6 0V3M7 3v18M19 3c-3 1-5 6-5 11h5M19 3v18",
  basket: "M2 9h20l-3 12H5L2 9ZM6 9l4-6m8 6-4-6m-5 10v4m6-4v4",
  globe: "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM2 12h20M12 2q-8 10 0 20 8-10 0-20Z",
  phone: "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2ZM11 18h2",
  heart: "M12 21 3.5 12.5C-2 6 6.5-.5 12 5.5 17.5-.5 26 6 20.5 12.5Z",
  down: "m6 9 6 6 6-6", left:"m15 6-6 6 6 6", right:"m9 6 6 6-6 6",
  arrow:"M4 12h16m-7-7 7 7-7 7", close:"M6 6l12 12M6 18 18 6",
  spark:"m10 4 2.5 7L19 13.5 12.5 16 10 23l-2.5-7L1 13.5 7.5 11ZM19 1v6m-3-3h6",
  search:"M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0Zm-2 5.5 5 5",
  tag:"M3 3h10l9 9-10 10-9-9ZM9 8a1 1 0 1 1-2 0 1 1 0 1 1 2 0Z",
  filter:"M3 7h3m6 0h9M3 17h10m6 0h2M12 7a3 3 0 1 1-6 0 3 3 0 1 1 6 0Zm7 10a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z",
  sort:"M7 20V4m-4 4 4-4 4 4m6-4v16m-4-4 4 4 4-4",
  grid:"M3 3h7v7H3Zm11 0h7v7h-7ZM3 14h7v7H3Zm11 0h7v7h-7Z",
};

export function icon(name) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox","0 0 24 24");
  svg.setAttribute("class","icon-"+name);
  svg.setAttribute("aria-hidden","true");
  const path = document.createElementNS(svg.namespaceURI,"path");
  path.setAttribute("d",paths[name]);
  path.setAttribute("stroke","currentColor");
  path.setAttribute("fill","none");
  path.setAttribute("stroke-width","1.9");
  path.setAttribute("stroke-linecap","round");
  path.setAttribute("stroke-linejoin","round");
  svg.append(path);
  return svg;
}
