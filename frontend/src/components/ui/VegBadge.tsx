interface VegBadgeProps {
  isVeg: boolean;
  showLabel?: boolean;
}

export function VegBadge({ isVeg, showLabel = false }: VegBadgeProps) {
  return (
    <span className="inline-flex items-center gap-1.5">
      <span
        aria-label={isVeg ? 'Vegetarian' : 'Non-vegetarian'}
        title={isVeg ? 'Vegetarian' : 'Non-vegetarian'}
        className={`inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-[4px] border-[1.5px] ${
          isVeg ? 'border-herb-600' : 'border-tomato-600'
        }`}
      >
        <span
          className={`h-2 w-2 rounded-full ${isVeg ? 'bg-herb-600' : 'bg-tomato-600'}`}
        />
      </span>
      {showLabel && (
        <span className={`text-xs font-semibold ${isVeg ? 'text-herb-700' : 'text-tomato-700'}`}>
          {isVeg ? 'Veg' : 'Non-veg'}
        </span>
      )}
    </span>
  );
}
