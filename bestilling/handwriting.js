(()=>{'use strict';
/* Perfect Freehand source, TypeScript type annotations removed for standalone JavaScript.
MIT License

Copyright (c) 2021 Stephen Ruiz Ltd

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

*/
const PF=(()=>{/**
 * Constants used throughout the stroke generation algorithm.
 * @internal
 */

const { PI } = Math

/**
 * Rate of change for simulated pressure.
 * Controls how quickly pressure changes based on drawing velocity.
 * Higher values make pressure more responsive to speed changes.
 */
const RATE_OF_PRESSURE_CHANGE = 0.275

/**
 * PI with a tiny offset to fix browser rendering artifacts.
 * Some browsers render strokes incorrectly when using exact PI.
 */
const FIXED_PI = PI + 0.0001

/**
 * Number of segments for rounded start caps.
 */
const START_CAP_SEGMENTS = 13

/**
 * Number of segments for rounded end caps.
 * Higher than start caps for smoother appearance at stroke endings.
 */
const END_CAP_SEGMENTS = 29

/**
 * Number of segments for sharp corner caps.
 */
const CORNER_CAP_SEGMENTS = 13

/**
 * Pixels to skip at the end of a stroke to reduce noise.
 */
const END_NOISE_THRESHOLD = 3

/**
 * Minimum interpolation factor for streamline.
 * Used when streamline is at maximum (1.0).
 */
const MIN_STREAMLINE_T = 0.15

/**
 * Range for interpolation factor calculation.
 * Added to MIN_STREAMLINE_T based on (1 - streamline).
 */
const STREAMLINE_T_RANGE = 0.85

/**
 * Minimum stroke radius to prevent invisible strokes.
 */
const MIN_RADIUS = 0.01

/**
 * Default pressure for the first point of a stroke.
 * Lower than subsequent points to prevent fat starts,
 * since drawn lines almost always start slow.
 */
const DEFAULT_FIRST_PRESSURE = 0.25

/**
 * Default pressure for subsequent points when no pressure is provided.
 */
const DEFAULT_PRESSURE = 0.5

/**
 * Unit offset vector used as placeholder for initial vector
 * and for creating a second point when only one point is provided.
 */
const UNIT_OFFSET = [1, 1]


/**
 * Negate a vector.
 * @param A
 * @internal
 */
function neg(A) {
  return [-A[0], -A[1]]
}

/**
 * Add vectors.
 * @param A
 * @param B
 * @internal
 */
function add(A, B) {
  return [A[0] + B[0], A[1] + B[1]]
}

/**
 * Add vectors into an existing output vector (allocation-free).
 * @param out Output vector to mutate
 * @param A
 * @param B
 * @internal
 */
function addInto(out, A, B) {
  out[0] = A[0] + B[0]
  out[1] = A[1] + B[1]
  return out
}

/**
 * Subtract vectors.
 * @param A
 * @param B
 * @internal
 */
function sub(A, B) {
  return [A[0] - B[0], A[1] - B[1]]
}

/**
 * Subtract vectors into an existing output vector (allocation-free).
 * @param out Output vector to mutate
 * @param A
 * @param B
 * @internal
 */
function subInto(out, A, B) {
  out[0] = A[0] - B[0]
  out[1] = A[1] - B[1]
  return out
}

/**
 * Vector multiplication by scalar
 * @param A
 * @param n
 * @internal
 */
function mul(A, n) {
  return [A[0] * n, A[1] * n]
}

/**
 * Vector multiplication by scalar into an existing output vector (allocation-free).
 * @param out Output vector to mutate
 * @param A
 * @param n
 * @internal
 */
function mulInto(out, A, n) {
  out[0] = A[0] * n
  out[1] = A[1] * n
  return out
}

/**
 * Vector division by scalar.
 * @param A
 * @param n
 * @internal
 */
function div(A, n) {
  return [A[0] / n, A[1] / n]
}

/**
 * Perpendicular rotation of a vector A
 * @param A
 * @internal
 */
function per(A) {
  return [A[1], -A[0]]
}

/**
 * Perpendicular rotation into an existing output vector (allocation-free).
 * @param out Output vector to mutate
 * @param A
 * @internal
 */
function perInto(out, A) {
  const temp = A[0]
  out[0] = A[1]
  out[1] = -temp
  return out
}

/**
 * Dot product
 * @param A
 * @param B
 * @internal
 */
function dpr(A, B) {
  return A[0] * B[0] + A[1] * B[1]
}

/**
 * Get whether two vectors are equal.
 * @param A
 * @param B
 * @internal
 */
function isEqual(A, B) {
  return A[0] === B[0] && A[1] === B[1]
}

/**
 * Length of the vector
 * @param A
 * @internal
 */
function len(A) {
  return Math.hypot(A[0], A[1])
}

/**
 * Length of the vector squared
 * @param A
 * @internal
 */
function len2(A) {
  return A[0] * A[0] + A[1] * A[1]
}

/**
 * Dist length from A to B squared (inlined for performance).
 * @param A
 * @param B
 * @internal
 */
function dist2(A, B) {
  const dx = A[0] - B[0]
  const dy = A[1] - B[1]
  return dx * dx + dy * dy
}

/**
 * Get normalized / unit vector.
 * @param A
 * @internal
 */
function uni(A) {
  return div(A, len(A))
}

/**
 * Dist length from A to B
 * @param A
 * @param B
 * @internal
 */
function dist(A, B) {
  return Math.hypot(A[1] - B[1], A[0] - B[0])
}

/**
 * Mean between two vectors or mid vector between two vectors
 * @param A
 * @param B
 * @internal
 */
function med(A, B) {
  return mul(add(A, B), 0.5)
}

/**
 * Rotate a vector around another vector by r (radians)
 * @param A vector
 * @param C center
 * @param r rotation in radians
 * @internal
 */
function rotAround(A, C, r) {
  const s = Math.sin(r)
  const c = Math.cos(r)

  const px = A[0] - C[0]
  const py = A[1] - C[1]

  const nx = px * c - py * s
  const ny = px * s + py * c

  return [nx + C[0], ny + C[1]]
}

/**
 * Rotate a vector around another vector by r (radians) into an existing output vector (allocation-free).
 * @param out Output vector to mutate
 * @param A vector
 * @param C center
 * @param r rotation in radians
 * @internal
 */
function rotAroundInto(out, A, C, r) {
  const s = Math.sin(r)
  const c = Math.cos(r)

  const px = A[0] - C[0]
  const py = A[1] - C[1]

  const nx = px * c - py * s
  const ny = px * s + py * c

  out[0] = nx + C[0]
  out[1] = ny + C[1]
  return out
}

/**
 * Interpolate vector A to B with a scalar t
 * @param A
 * @param B
 * @param t scalar
 * @internal
 */
function lrp(A, B, t) {
  return add(A, mul(sub(B, A), t))
}

/**
 * Interpolate vector A to B with a scalar t into an existing output vector (allocation-free).
 * @param out Output vector to mutate
 * @param A
 * @param B
 * @param t scalar
 * @internal
 */
function lrpInto(out, A, B, t) {
  const dx = B[0] - A[0]
  const dy = B[1] - A[1]
  out[0] = A[0] + dx * t
  out[1] = A[1] + dy * t
  return out
}

/**
 * Project a point A in the direction B by a scalar c
 * @param A
 * @param B
 * @param c
 * @internal
 */
function prj(A, B, c) {
  return add(A, mul(B, c))
}

/**
 * Project a point A in the direction B by a scalar c into an existing output vector (allocation-free).
 * @param out Output vector to mutate
 * @param A
 * @param B
 * @param c
 * @internal
 */
function prjInto(out, A, B, c) {
  out[0] = A[0] + B[0] * c
  out[1] = A[1] + B[1] * c
  return out
}

/**
 * Compute a radius based on the pressure.
 * @param size
 * @param thinning
 * @param pressure
 * @param easing
 * @internal
 */
function getStrokeRadius(
  size,
  thinning,
  pressure,
  easing = (t) => t
) {
  return size * easing(0.5 - thinning * (0.5 - pressure))
}


const { min } = Math

/**
 * Simulate pressure based on the distance between points and stroke size.
 * This creates a natural-looking pressure effect based on drawing velocity.
 *
 * @param prevPressure The previous pressure value
 * @param distance The distance from the previous point
 * @param size The base stroke size
 * @returns The simulated pressure value (0-1)
 * @internal
 */
function simulatePressure(
  prevPressure,
  distance,
  size
) {
  // Speed of change - how fast should the pressure be changing?
  const sp = min(1, distance / size)
  // Rate of change - how much of a change is there?
  const rp = min(1, 1 - sp)
  // Accelerate the pressure
  return min(
    1,
    prevPressure + (rp - prevPressure) * (sp * RATE_OF_PRESSURE_CHANGE)
  )
}




// Scratch buffer for allocation-free vector calculation in hot loop
const _vectorDiff = [0, 0]

/**
 * Check if a pressure value is valid (defined and non-negative).
 * Returns false for undefined, NaN, and negative values.
 */
function isValidPressure(pressure) {
  return pressure != null && pressure >= 0
}

/**
 * ## getStrokePoints
 * @description Get an array of points as objects with an adjusted point, pressure, vector, distance, and runningLength.
 * @param points An array of points (as `[x, y, pressure]` or `{x, y, pressure}`). Pressure is optional in both cases.
 * @param options (optional) An object with options.
 * @param options.size	The base size (diameter) of the stroke.
 * @param options.thinning The effect of pressure on the stroke's size.
 * @param options.smoothing	How much to soften the stroke's edges.
 * @param options.easing	An easing function to apply to each point's pressure.
 * @param options.simulatePressure Whether to simulate pressure based on velocity.
 * @param options.start Cap, taper and easing for the start of the line.
 * @param options.end Cap, taper and easing for the end of the line.
 * @param options.last Whether to handle the points as a completed stroke.
 */
function getStrokePoints(points, options = {}) {
  const { streamline = 0.5, size = 16, last: isComplete = false } = options

  // If we don't have any points, return an empty array.
  if (points.length === 0) return []

  // Find the interpolation level between points.
  const t = MIN_STREAMLINE_T + (1 - streamline) * STREAMLINE_T_RANGE

  // Whatever the input is, make sure that the points are in number[][].
  let pts = Array.isArray(points[0])
    ? (points)
    : (points).map(({ x, y, pressure = DEFAULT_PRESSURE }) => [
        x,
        y,
        pressure,
      ])

  // Add extra points between the two, to help avoid "dash" lines
  // for strokes with tapered start and ends. Don't mutate the
  // input array!
  if (pts.length === 2) {
    const last = pts[1]
    pts = pts.slice(0, -1)
    for (let i = 1; i < 5; i++) {
      pts.push(lrp(pts[0], last, i / 4))
    }
  }

  // If there's only one point, add another point at a 1pt offset.
  // Don't mutate the input array!
  if (pts.length === 1) {
    pts = [...pts, [...add(pts[0], UNIT_OFFSET), ...pts[0].slice(2)]]
  }

  // The strokePoints array will hold the points for the stroke.
  // Start it out with the first point, which needs no adjustment.
  const strokePoints = [
    {
      point: [pts[0][0], pts[0][1]],
      pressure: isValidPressure(pts[0][2]) ? pts[0][2] : DEFAULT_FIRST_PRESSURE,
      vector: [...UNIT_OFFSET],
      distance: 0,
      runningLength: 0,
    },
  ]

  // A flag to see whether we've already reached out minimum length
  let hasReachedMinimumLength = false

  // We use the runningLength to keep track of the total distance
  let runningLength = 0

  // We're set this to the latest point, so we can use it to calculate
  // the distance and vector of the next point.
  let prev = strokePoints[0]

  const max = pts.length - 1

  // Iterate through all of the points, creating StrokePoints.
  for (let i = 1; i < pts.length; i++) {
    const point =
      isComplete && i === max
        ? // If we're at the last point, and `options.last` is true,
          // then add the actual input point.
          [pts[i][0], pts[i][1]]
        : // Otherwise, using the t calculated from the streamline
          // option, interpolate a new point between the previous
          // point the current point.
          lrp(prev.point, pts[i], t)

    // If the new point is the same as the previous point, skip ahead.
    if (isEqual(prev.point, point)) continue

    // How far is the new point from the previous point?
    const distance = dist(point, prev.point)

    // Add this distance to the total "running length" of the line.
    runningLength += distance

    // At the start of the line, we wait until the new point is a
    // certain distance away from the original point, to avoid noise
    if (i < max && !hasReachedMinimumLength) {
      if (runningLength < size) continue
      hasReachedMinimumLength = true
      // TODO: Backfill the missing points so that tapering works correctly.
    }
    // Create a new strokepoint (it will be the new "previous" one).
    // Use scratch buffer for vector difference to reduce allocations
    subInto(_vectorDiff, prev.point, point)
    prev = {
      // The adjusted point
      point,
      // The input pressure (or default if not specified)
      pressure: isValidPressure(pts[i][2]) ? pts[i][2] : DEFAULT_PRESSURE,
      // The vector from the current point to the previous point
      vector: uni(_vectorDiff),
      // The distance between the current point and the previous point
      distance,
      // The total distance so far
      runningLength,
    }

    // Push it to the strokePoints array.
    strokePoints.push(prev)
  }

  // Set the vector of the first point to be the same as the second point.
  strokePoints[0].vector = strokePoints[1]?.vector || [0, 0]

  return strokePoints
}






// Scratch buffers for allocation-free hot loop calculations
const _offset = [0, 0]
const _tl = [0, 0]
const _tr = [0, 0]

/**
 * Draw a dot (circle) for very short strokes.
 */
function drawDot(center, radius) {
  const offsetPoint = add(center, [1, 1])
  const start = prj(center, uni(per(sub(center, offsetPoint))), -radius)
  const dotPts = []
  const step = 1 / START_CAP_SEGMENTS
  for (let t = step; t <= 1; t += step) {
    dotPts.push(rotAround(start, center, FIXED_PI * 2 * t))
  }
  return dotPts
}

/**
 * Draw a rounded start cap by rotating points from right to left around the start point.
 */
function drawRoundStartCap(
  center,
  rightPoint,
  segments
) {
  const cap = []
  const step = 1 / segments
  for (let t = step; t <= 1; t += step) {
    cap.push(rotAround(rightPoint, center, FIXED_PI * t))
  }
  return cap
}

/**
 * Draw a flat start cap with squared-off edges.
 */
function drawFlatStartCap(
  center,
  leftPoint,
  rightPoint
) {
  const cornersVector = sub(leftPoint, rightPoint)
  const offsetA = mul(cornersVector, 0.5)
  const offsetB = mul(cornersVector, 0.51)
  return [
    sub(center, offsetA),
    sub(center, offsetB),
    add(center, offsetB),
    add(center, offsetA),
  ]
}

/**
 * Draw a rounded end cap (1.5 turns to handle sharp end turns correctly).
 */
function drawRoundEndCap(
  center,
  direction,
  radius,
  segments
) {
  const cap = []
  const start = prj(center, direction, radius)
  const step = 1 / segments
  for (let t = step; t < 1; t += step) {
    cap.push(rotAround(start, center, FIXED_PI * 3 * t))
  }
  return cap
}

/**
 * Draw a flat end cap with squared-off edges.
 */
function drawFlatEndCap(center, direction, radius) {
  return [
    add(center, mul(direction, radius)),
    add(center, mul(direction, radius * 0.99)),
    sub(center, mul(direction, radius * 0.99)),
    sub(center, mul(direction, radius)),
  ]
}

/**
 * Compute the taper distance from a taper option value.
 * - false or undefined: no taper (0)
 * - true: taper the full length (max of size and totalLength)
 * - number: use that exact taper distance
 */
function computeTaperDistance(
  taper,
  size,
  totalLength
) {
  if (taper === false || taper === undefined) return 0
  if (taper === true) return Math.max(size, totalLength)
  return taper
}

/**
 * Compute the initial pressure by averaging the first few points.
 * This prevents "fat starts" since drawn lines almost always start slow.
 */
function computeInitialPressure(
  points,
  shouldSimulatePressure,
  size
) {
  return points.slice(0, 10).reduce((acc, curr) => {
    let pressure = curr.pressure
    if (shouldSimulatePressure) {
      pressure = simulatePressure(acc, curr.distance, size)
    }
    return (acc + pressure) / 2
  }, points[0].pressure)
}

/**
 * ## getStrokeOutlinePoints
 * @description Get an array of points (as `[x, y]`) representing the outline of a stroke.
 * @param points An array of StrokePoints as returned from `getStrokePoints`.
 * @param options (optional) An object with options.
 * @param options.size	The base size (diameter) of the stroke.
 * @param options.thinning The effect of pressure on the stroke's size.
 * @param options.smoothing	How much to soften the stroke's edges.
 * @param options.easing	An easing function to apply to each point's pressure.
 * @param options.simulatePressure Whether to simulate pressure based on velocity.
 * @param options.start Cap, taper and easing for the start of the line.
 * @param options.end Cap, taper and easing for the end of the line.
 * @param options.last Whether to handle the points as a completed stroke.
 */
function getStrokeOutlinePoints(
  points,
  options = {}
) {
  const {
    size = 16,
    smoothing = 0.5,
    thinning = 0.5,
    simulatePressure: shouldSimulatePressure = true,
    easing = (t) => t,
    start = {},
    end = {},
    last: isComplete = false,
  } = options

  const { cap: capStart = true, easing: taperStartEase = (t) => t * (2 - t) } =
    start

  const { cap: capEnd = true, easing: taperEndEase = (t) => --t * t * t + 1 } =
    end

  // We can't do anything with an empty array or a stroke with negative size.
  if (points.length === 0 || size <= 0) {
    return []
  }

  // The total length of the line
  const totalLength = points[points.length - 1].runningLength

  const taperStart = computeTaperDistance(start.taper, size, totalLength)
  const taperEnd = computeTaperDistance(end.taper, size, totalLength)

  // The minimum allowed distance between points (squared)
  const minDistance = Math.pow(size * smoothing, 2)

  // Our collected left and right points
  const leftPts = []
  const rightPts = []

  // Previous pressure (averaged from first few points to prevent fat starts)
  let prevPressure = computeInitialPressure(
    points,
    shouldSimulatePressure,
    size
  )

  // The current radius
  let radius = getStrokeRadius(
    size,
    thinning,
    points[points.length - 1].pressure,
    easing
  )

  // The radius of the first saved point
  let firstRadius = undefined

  // Previous vector
  let prevVector = points[0].vector

  // Previous left and right points
  let prevLeftPoint = points[0].point
  let prevRightPoint = prevLeftPoint

  // Temporary left and right points
  let tempLeftPoint = prevLeftPoint
  let tempRightPoint = prevRightPoint

  // Keep track of whether the previous point is a sharp corner
  // ... so that we don't detect the same corner twice
  let isPrevPointSharpCorner = false

  /*
    Find the outline's left and right points

    Iterating through the points and populate the rightPts and leftPts arrays,
    skipping the first and last pointsm, which will get caps later on.
  */

  for (let i = 0; i < points.length; i++) {
    let { pressure } = points[i]
    const { point, vector, distance, runningLength } = points[i]
    const isLastPoint = i === points.length - 1

    // Removes noise from the end of the line
    if (!isLastPoint && totalLength - runningLength < END_NOISE_THRESHOLD) {
      continue
    }

    /*
      Calculate the radius

      If not thinning, the current point's radius will be half the size; or
      otherwise, the size will be based on the current (real or simulated)
      pressure.
    */

    if (thinning) {
      if (shouldSimulatePressure) {
        // If we're simulating pressure, then do so based on the distance
        // between the current point and the previous point, and the size
        // of the stroke. Otherwise, use the input pressure.
        pressure = simulatePressure(prevPressure, distance, size)
      }

      radius = getStrokeRadius(size, thinning, pressure, easing)
    } else {
      radius = size / 2
    }

    if (firstRadius === undefined) {
      firstRadius = radius
    }

    /*
      Apply tapering

      If the current length is within the taper distance at either the
      start or the end, calculate the taper strengths. Apply the smaller
      of the two taper strengths to the radius.
    */

    const taperStartStrength =
      runningLength < taperStart
        ? taperStartEase(runningLength / taperStart)
        : 1

    const taperEndStrength =
      totalLength - runningLength < taperEnd
        ? taperEndEase((totalLength - runningLength) / taperEnd)
        : 1

    radius = Math.max(
      MIN_RADIUS,
      radius * Math.min(taperStartStrength, taperEndStrength)
    )

    /* Add points to left and right */

    /*
      Handle sharp corners

      Find the difference (dot product) between the current and next vector.
      If the next vector is at more than a right angle to the current vector,
      draw a cap at the current point.
    */

    const nextVector = (!isLastPoint ? points[i + 1] : points[i]).vector
    const nextDpr = !isLastPoint ? dpr(vector, nextVector) : 1.0
    const prevDpr = dpr(vector, prevVector)

    const isPointSharpCorner = prevDpr < 0 && !isPrevPointSharpCorner
    const isNextPointSharpCorner = nextDpr !== null && nextDpr < 0

    if (isPointSharpCorner || isNextPointSharpCorner) {
      // It's a sharp corner. Draw a rounded cap and move on to the next point
      // Considering saving these and drawing them later? So that we can avoid
      // crossing future points.

      // Use mutable operations for the offset calculation
      perInto(_offset, prevVector)
      mulInto(_offset, _offset, radius)

      const step = 1 / CORNER_CAP_SEGMENTS
      for (let t = 0; t <= 1; t += step) {
        // Calculate left point: rotate (point - offset) around point
        subInto(_tl, point, _offset)
        rotAroundInto(_tl, _tl, point, FIXED_PI * t)
        tempLeftPoint = [_tl[0], _tl[1]]
        leftPts.push(tempLeftPoint)

        // Calculate right point: rotate (point + offset) around point
        addInto(_tr, point, _offset)
        rotAroundInto(_tr, _tr, point, FIXED_PI * -t)
        tempRightPoint = [_tr[0], _tr[1]]
        rightPts.push(tempRightPoint)
      }

      prevLeftPoint = tempLeftPoint
      prevRightPoint = tempRightPoint

      if (isNextPointSharpCorner) {
        isPrevPointSharpCorner = true
      }
      continue
    }

    isPrevPointSharpCorner = false

    // Handle the last point
    if (isLastPoint) {
      perInto(_offset, vector)
      mulInto(_offset, _offset, radius)
      leftPts.push(sub(point, _offset))
      rightPts.push(add(point, _offset))
      continue
    }

    /*
      Add regular points

      Project points to either side of the current point, using the
      calculated size as a distance. If a point's distance to the
      previous point on that side greater than the minimum distance
      (or if the corner is kinda sharp), add the points to the side's
      points array.
    */

    // Use mutable operations for offset calculation
    lrpInto(_offset, nextVector, vector, nextDpr)
    perInto(_offset, _offset)
    mulInto(_offset, _offset, radius)

    subInto(_tl, point, _offset)
    tempLeftPoint = [_tl[0], _tl[1]]

    if (i <= 1 || dist2(prevLeftPoint, tempLeftPoint) > minDistance) {
      leftPts.push(tempLeftPoint)
      prevLeftPoint = tempLeftPoint
    }

    addInto(_tr, point, _offset)
    tempRightPoint = [_tr[0], _tr[1]]

    if (i <= 1 || dist2(prevRightPoint, tempRightPoint) > minDistance) {
      rightPts.push(tempRightPoint)
      prevRightPoint = tempRightPoint
    }

    // Set variables for next iteration
    prevPressure = pressure
    prevVector = vector
  }

  /*
    Drawing caps

    Now that we have our points on either side of the line, we need to
    draw caps at the start and end. Tapered lines don't have caps, but
    may have dots for very short lines.
  */

  const firstPoint = [points[0].point[0], points[0].point[1]]

  const lastPoint =
    points.length > 1
      ? [points[points.length - 1].point[0], points[points.length - 1].point[1]]
      : add(points[0].point, [1, 1])

  const startCap = []

  const endCap = []

  // Draw a dot for very short or completed strokes
  if (points.length === 1) {
    if (!(taperStart || taperEnd) || isComplete) {
      return drawDot(firstPoint, firstRadius || radius)
    }
  } else {
    // Draw start cap (unless tapered)
    if (taperStart || (taperEnd && points.length === 1)) {
      // The start point is tapered, noop
    } else if (capStart) {
      startCap.push(
        ...drawRoundStartCap(firstPoint, rightPts[0], START_CAP_SEGMENTS)
      )
    } else {
      startCap.push(...drawFlatStartCap(firstPoint, leftPts[0], rightPts[0]))
    }

    // Draw end cap (unless tapered)
    const direction = per(neg(points[points.length - 1].vector))

    if (taperEnd || (taperStart && points.length === 1)) {
      // Tapered end - push the last point to the line
      endCap.push(lastPoint)
    } else if (capEnd) {
      endCap.push(
        ...drawRoundEndCap(lastPoint, direction, radius, END_CAP_SEGMENTS)
      )
    } else {
      endCap.push(...drawFlatEndCap(lastPoint, direction, radius))
    }
  }

  /*
    Return the points in the correct winding order: begin on the left side, then
    continue around the end cap, then come back along the right side, and finally
    complete the start cap.
  */

  return leftPts.concat(endCap, rightPts.reverse(), startCap)
}




/**
 * ## getStroke
 * @description Get an array of points describing a polygon that surrounds the input points.
 * @param points An array of points (as `[x, y, pressure]` or `{x, y, pressure}`). Pressure is optional in both cases.
 * @param options (optional) An object with options.
 * @param options.size	The base size (diameter) of the stroke.
 * @param options.thinning The effect of pressure on the stroke's size.
 * @param options.smoothing	How much to soften the stroke's edges.
 * @param options.easing	An easing function to apply to each point's pressure.
 * @param options.simulatePressure Whether to simulate pressure based on velocity.
 * @param options.start Cap, taper and easing for the start of the line.
 * @param options.end Cap, taper and easing for the end of the line.
 * @param options.last Whether to handle the points as a completed stroke.
 */

function getStroke(
  points,
  options = {}
) {
  return getStrokeOutlinePoints(getStrokePoints(points, options), options)
}

return getStroke;})();

function create(W,GAP,H){
const clamp=(x,a,b)=>Math.max(a,Math.min(b,x));
function box(p){return p.reduce((b,v)=>[Math.min(b[0],v[0]),Math.min(b[1],v[1]),Math.max(b[2],v[0]),Math.max(b[3],v[1])],[Infinity,Infinity,-Infinity,-Infinity]);}
function median(a){const t=a.slice().sort((a,b)=>a-b);return t.length?t[Math.floor(t.length/2)]:0;}
function align(paths,strength){const groups=[];const entries=paths.map(p=>({p,b:box(p)}));for(const e of entries){const cy=(e.b[1]+e.b[3])/2;let g=groups.find(x=>Math.abs(x.cy-cy)<GAP*.45);if(!g){g={cy,items:[]};groups.push(g);}g.items.push(e);g.cy=median(g.items.map(i=>(i.b[1]+i.b[3])/2));}
return paths.map(p=>{const g=groups.find(x=>x.items.some(i=>i.p===p));const bodies=g.items.filter(i=>i.b[3]-i.b[1]>GAP*.22);const baseline=median((bodies.length?bodies:g.items).map(i=>i.b[3]));const target=Math.round((baseline+5)/GAP)*GAP-5;const dy=clamp(target-baseline,-GAP*.25,GAP*.25)*strength;return p.map(v=>[v[0],v[1]+dy,v[2]]);});}
function segmentDistance(p,a,b){const dx=b[0]-a[0],dy=b[1]-a[1],l=dx*dx+dy*dy,t=l?clamp(((p[0]-a[0])*dx+(p[1]-a[1])*dy)/l,0,1):0;return Math.hypot(p[0]-a[0]-t*dx,p[1]-a[1]-t*dy);}
function simplify(p,eps){if(p.length<3||eps<=0)return p.slice();const keep=new Set([0,p.length-1]),stack=[[0,p.length-1]];while(stack.length){const [a,b]=stack.pop();let best=eps,k=-1;for(let i=a+1;i<b;i++){const d=segmentDistance(p[i],p[a],p[b]);if(d>best){best=d;k=i;}}if(k>=0){keep.add(k);stack.push([a,k],[k,b]);}}return p.filter((_,i)=>keep.has(i));}
function curve(ctx,p,strength){ctx.moveTo(p[0][0],p[0][1]);for(let i=0;i<p.length-1;i++){const a=p[Math.max(0,i-1)],b=p[i],c=p[i+1],d=p[Math.min(p.length-1,i+2)],dist=Math.hypot(c[0]-b[0],c[1]-b[1]);if(!dist)continue;const limit=dist*.35,factor=strength/6;const ctrl=(x,y)=>{const l=Math.hypot(x,y);return l>limit?[x*limit/l,y*limit/l]:[x,y];};const u=ctrl((c[0]-a[0])*factor,(c[1]-a[1])*factor),v=ctrl((d[0]-b[0])*factor,(d[1]-b[1])*factor);ctx.bezierCurveTo(b[0]+u[0],b[1]+u[1],c[0]-v[0],c[1]-v[1],c[0],c[1]);}}
function normalize(paths,strength){if(!paths.length||!strength)return paths.map(p=>p.map(v=>v.slice()));const entries=paths.map((p,i)=>({p,i,b:box(p)}));const typical=Math.max(12,median(entries.map(e=>e.b[3]-e.b[1]).filter(h=>h>8))||GAP*.65);const major=entries.filter(e=>e.b[3]-e.b[1]>=typical*.35),lines=[];
for(const e of (major.length?major:entries).slice().sort((a,b)=>a.b[3]-b.b[3])){let line=lines.find(l=>Math.abs(l.base-e.b[3])<typical*.85);if(!line){line={base:e.b[3],items:[]};lines.push(line);}line.items.push(e);line.base=median(line.items.map(v=>v.b[3]));}
const assigned=new Set(lines.flatMap(l=>l.items.map(e=>e.i)));for(const e of entries){if(assigned.has(e.i))continue;let best=lines[0],cost=Infinity;for(const l of lines){const d=l.items.reduce((m,v)=>Math.min(m,Math.hypot(Math.max(0,v.b[0]-e.b[2],e.b[0]-v.b[2]),Math.max(0,v.b[1]-e.b[3],e.b[1]-v.b[3]))),Infinity);if(d<cost){cost=d;best=l;}}best.items.push(e);}
const out=paths.slice();for(const l of lines){const body=l.items.filter(e=>e.b[3]-e.b[1]>=typical*.35),bs=body.length?body:l.items;const base=median(bs.map(e=>e.b[3])),height=Math.max(8,median(bs.map(e=>e.b[3]-e.b[1])));const centers=bs.map(e=>[(e.b[0]+e.b[2])/2,e.b[3]]),mx=centers.reduce((a,v)=>a+v[0],0)/centers.length,my=centers.reduce((a,v)=>a+v[1],0)/centers.length;const denom=centers.reduce((a,v)=>a+(v[0]-mx)**2,0);const slope=denom?clamp(centers.reduce((a,v)=>a+(v[0]-mx)*(v[1]-my),0)/denom,-.28,.28):0;const target=Math.round((base+5)/GAP)*GAP-5,shift=clamp(target-base,-GAP*.6,GAP*.6);const sy=1+(clamp(GAP*.72/height,.65,1.35)-1)*strength;
for(const e of l.items){out[e.i]=e.p.map(v=>[v[0],clamp(base+(v[1]-base-slope*(v[0]-mx)*strength)*sy+shift*strength,0,Math.max(H,v[1])),v[2]]);}}return out;}
// Sample actual cubic curves using the existing bounded control-point routine.
function sampleBezier(p,strength){
 if(p.length<3||strength<=0)return p.map(v=>v.slice());
 const out=[];let last=null,i=0;
 curve({moveTo(x,y){last=[x,y,p[0][2]??.5];out.push(last);},bezierCurveTo(x1,y1,x2,y2,x3,y3){
  while(i+1<p.length&&p[i][0]===p[i+1][0]&&p[i][1]===p[i+1][1])i++;
  const a=last,b=p[Math.min(++i,p.length-1)],pressure=b[2]??.5;
  const steps=Math.max(2,Math.min(20,Math.ceil(Math.hypot(x1-a[0],y1-a[1])/3+Math.hypot(x2-x1,y2-y1)/3+Math.hypot(x3-x2,y3-y2)/3)));
  for(let j=1;j<=steps;j++){const t=j/steps,u=1-t;out.push([u*u*u*a[0]+3*u*u*t*x1+3*u*t*t*x2+t*t*t*x3,u*u*u*a[1]+3*u*u*t*y1+3*u*t*t*y2+t*t*t*y3,a[2]+(pressure-a[2])*t]);}
  last=out.at(-1);
 }},p,strength);
 return out.length?out:p.map(v=>v.slice());
}
// Use a shared vertical shift for connected/nearby strokes so dots and crossbars stay attached.
function safeAlign(paths,strength){
 if(!paths.length||!strength)return paths.map(p=>p.map(v=>v.slice()));
 const proposed=align(paths,strength),boxes=paths.map(box),parents=paths.map((_,i)=>i);
 const root=i=>{while(parents[i]!==i){parents[i]=parents[parents[i]];i=parents[i];}return i;};
 for(let i=0;i<boxes.length;i++)for(let j=i+1;j<boxes.length;j++){
  const a=boxes[i],b=boxes[j],dx=Math.max(0,a[0]-b[2],b[0]-a[2]),dy=Math.max(0,a[1]-b[3],b[1]-a[3]);
  if(dx<=3&&dy<=GAP*.32)parents[root(j)]=root(i);
 }
 const shifts=new Map();for(let i=0;i<paths.length;i++){const k=root(i),v=proposed[i][0][1]-paths[i][0][1];if(!shifts.has(k))shifts.set(k,[]);shifts.get(k).push(v);}
 return paths.map((p,i)=>{const dy=clamp(median(shifts.get(root(i))),-GAP*.12,GAP*.12);return p.map(v=>[v[0],v[1]+dy,v[2]]);});
}
// Group overlapping strokes into approximate glyphs, keeping detached dots/crossbars nearby.
// This is geometry, not character segmentation or OCR.
function glyphNormalize(paths,slantPower,heightPower){
 if(!paths.length||(!slantPower&&!heightPower))return paths.map(p=>p.map(v=>v.slice()));
 const boxes=paths.map(box),parents=paths.map((_,i)=>i),root=i=>{while(parents[i]!==i){parents[i]=parents[parents[i]];i=parents[i];}return i;};
 const typical=median(boxes.map(b=>b[3]-b[1]).filter(h=>h>=8))||GAP*.7;
 for(let i=0;i<boxes.length;i++)for(let j=i+1;j<boxes.length;j++){const a=boxes[i],b=boxes[j],overlap=Math.min(a[2],b[2])-Math.max(a[0],b[0]),dx=Math.max(0,-overlap),dy=Math.max(0,a[1]-b[3],b[1]-a[3]);if((overlap>=0&&dy<=typical*.35)||(dx<=2&&dy<=2))parents[root(j)]=root(i);}
 const groups=new Map();for(let i=0;i<paths.length;i++){const k=root(i);if(!groups.has(k))groups.set(k,[]);groups.get(k).push(i);}
 const entries=[...groups.values()].map(ids=>({ids,b:box(ids.flatMap(i=>paths[i]))}));
 const lines=[];for(const e of entries.slice().sort((a,b)=>a.b[3]-b.b[3])){let l=lines.find(l=>Math.abs(l.base-e.b[3])<=typical*.65);if(!l){l={base:e.b[3],items:[]};lines.push(l);}l.items.push(e);l.base=median(l.items.map(e=>e.b[3]));}
 const out=paths.map(p=>p.map(v=>v.slice()));
 for(const l of lines){const heights=l.items.map(e=>e.b[3]-e.b[1]).filter(h=>h>=typical*.48);const target=median(heights)||typical;
 for(const e of l.items){const b=e.b,h=b[3]-b[1],w=b[2]-b[0];if(h<typical*.4||w>h*2.2)continue; // punctuation and connected wide words stay intact
 const ratios=[];for(const i of e.ids){const p=paths[i];for(let j=1;j<p.length;j++){const dx=p[j][0]-p[j-1][0],dy=p[j][1]-p[j-1][1];if(Math.abs(dy)>=1&&Math.abs(dx/dy)<=.55)ratios.push(dx/dy);}}
 const shear=ratios.length>=3?clamp(median(ratios),-.32,.32)*slantPower:0;
 // Do not force capitals, ascenders and descenders to identical heights.
 const scaleY=1+(clamp(target/Math.max(h,1),.78,1.22)-1)*heightPower*.75;
 const base=b[3],shift=clamp(l.base-base,-typical*.15,typical*.15)*heightPower*.45;
 for(const i of e.ids)out[i]=paths[i].map(v=>[clamp(v[0]-shear*(v[1]-base),0,W),clamp(base+(v[1]-base)*scaleY+shift,0,Math.max(H,v[1])),v[2]]);
 }}return out;
}
// Conservative geometric spacing. No recognition or changes to original ink.
function normalizeSpacing(paths,letterPower,wordPower,penSize=4){
 if(!paths.length||(!letterPower&&!wordPower))return paths.map(p=>p.map(v=>v.slice()));
 const boxes=paths.map(box),parent=paths.map((_,i)=>i),root=i=>{while(parent[i]!==i){parent[i]=parent[parent[i]];i=parent[i];}return i;};
 const typical=median(boxes.map(b=>b[3]-b[1]).filter(h=>h>=8))||GAP*.7;
 // Keep touching strokes, dots, accents and crossbars as one unit.
 for(let i=0;i<boxes.length;i++)for(let j=i+1;j<boxes.length;j++){const a=boxes[i],b=boxes[j],dx=Math.max(0,a[0]-b[2],b[0]-a[2]),dy=Math.max(0,a[1]-b[3],b[1]-a[3]);if((dx===0&&dy<=typical*.38)||(dx<=Math.min(2,penSize/2)&&dy<=2))parent[root(j)]=root(i);}
 const units=new Map();for(let i=0;i<paths.length;i++){const k=root(i);if(!units.has(k))units.set(k,[]);units.get(k).push(i);}
 const groups=[...units.values()].map(ids=>({ids,b:box(ids.flatMap(i=>paths[i]))}));
 const lines=[];
 for(const g of groups.slice().sort((a,b)=>a.b[3]-b.b[3])){const h=g.b[3]-g.b[1];if(h<typical*.35)continue;let l=lines.find(l=>Math.abs(l.base-g.b[3])<=typical*.65);if(!l){l={base:g.b[3],items:[]};lines.push(l);}l.items.push(g);l.base=median(l.items.map(v=>v.b[3]));}
 if(!lines.length)return paths.map(p=>p.map(v=>v.slice()));
 for(const g of groups){if(lines.some(l=>l.items.includes(g)))continue;const cy=(g.b[1]+g.b[3])/2;let best=null,d=Infinity;for(const l of lines){const v=Math.abs(cy-(l.base-typical*.5));if(v<d){d=v;best=l;}}if(d<=typical*.85)best.items.push(g);}
 const out=paths.map(p=>p.map(v=>v.slice()));
 for(const l of lines){
  const items=l.items.sort((a,b)=>a.b[0]-b.b[0]);if(items.length<2)continue;
  const gaps=items.slice(1).map((g,i)=>g.b[0]-items[i].b[2]);
  const small=gaps.filter(g=>g>0&&g<typical*.38);
  const letterTarget=clamp(small.length?median(small)*.65:typical*.13,Math.max(2,penSize),Math.max(penSize,typical*.22));
  const wordThreshold=Math.max(typical*.48,letterTarget*2.8);
  const wordTarget=Math.max(typical*.52,letterTarget*3.2);
  let right=items[0].b[2],shift=0;
  for(let i=1;i<items.length;i++){
   const g=items[i],prev=items[i-1],gap=gaps[i-1],punct=(g.b[3]-g.b[1]<typical*.35)||(prev.b[3]-prev.b[1]<typical*.35);
   // Larger gaps and punctuation boundaries are treated as word separators.
   const word=gap>=wordThreshold||punct;
   let desired=gap;
   if(gap>0){if(word){if(gap>wordTarget)desired=gap+(wordTarget-gap)*wordPower;desired=Math.max(Math.min(gap,wordTarget),desired);}else{desired=gap+(letterTarget-gap)*letterPower;desired=Math.max(Math.min(gap,penSize),desired);}}
   // Do not create new bounding-box intersections or enlarge existing ones.
   const nextShift=right+desired-g.b[0];shift=clamp(nextShift,-g.b[0],W-g.b[2]);
   if(g.b[0]+shift<right+Math.min(gap,0)-1e-6){ // no space to fit: retain original positions for entire line
    for(const u of items)for(const id of u.ids)out[id]=paths[id].map(v=>v.slice());
    break;
   }
   for(const id of g.ids)out[id]=paths[id].map(v=>[v[0]+shift,v[1],v[2]]);
   right=g.b[2]+shift;
  }
 }
 return out;
}
function method12(strokes,strength,slant,height,letter,word,penSize){const curved=strokes.map(p=>simplify(p,strength*.9)),normalized=normalize(curved,strength);const combo11=glyphNormalize(safeAlign(normalized,strength*.25),slant,height).map(p=>sampleBezier(p,strength*.55));return normalizeSpacing(combo11,letter,word,penSize);}

function classifyLine(p,paths,ids,anchors,current){
 const b=box(p),cy=(b[1]+b[3])/2, candidates=[...anchors.entries()];
 if(!candidates.length)return null;
 // Marks and crossbars near existing ink belong to that line, even if crossing a ruling.
 let nearest=null,dist=Infinity;
 for(let i=0;i<paths.length;i++){const q=box(paths[i]),dx=Math.max(0,q[0]-b[2],b[0]-q[2]),dy=Math.max(0,q[1]-b[3],b[1]-q[3]);if(dx<=GAP*.28&&dy<=GAP*.28){const d=dx+dy;if(d<dist){dist=d;nearest=ids[i];}}}
 if(nearest!==null)return nearest;
 const prev=anchors.get(current);
 // Tall single strokes that cross a ruling are not a new line on their own.
 if(prev&&Math.abs(cy-prev.y)<=GAP*.57)return current;
 let best=null,delta=Infinity;for(const [id,a] of candidates){const d=Math.abs(cy-a.y);if(d<delta){delta=d;best=id;}}
 if(delta<=GAP*.46)return best;
 return null;
}

function cleanOne(paths,v){
 if(!paths.length)return [];
 const [size,strength,slant,height,letter,word]=v;
 try{const result=method12(paths,strength,slant,height,letter,word,size);
 if(result.length!==paths.length||result.some(p=>!p.length||p.some(q=>!q.every(Number.isFinite))))return null;
 // Keep a line in its original vertical neighbourhood, not on a different ruling.
 const before=box(paths.flat()),after=box(result.flat()),mid=(before[1]+before[3])/2,other=(after[1]+after[3])/2,dy=clamp(mid-other,-GAP*.35,GAP*.35);
 return result.map(p=>p.map(q=>[q[0],q[1]+dy,q[2]]));
 }catch{return null;}
}

let strokes=[],groups=[],currentGroup=null,nextGroupId=1,corrections=new Map(),settings=[2,1,0,1,1,1];const values=()=>settings;
function boundsOverlap(a,b,pad=0){return Math.max(0,Math.min(a[2]+pad,b[2]+pad)-Math.max(a[0]-pad,b[0]-pad))*Math.max(0,Math.min(a[3]+pad,b[3]+pad)-Math.max(a[1]-pad,b[1]-pad));}
function groupBounds(g,raw=false){return box(g.indices.flatMap(i=>raw?strokes[i]:(corrections.get(i)?.p||strokes[i])));}
function selectGroup(p,line,items,current,rawPaths){
 const b=box(p),h=b[3]-b[1];let best=null,cost=Infinity;
 for(const g of items){if(g.line!==line)continue;const q=box(g.indices.flatMap(i=>rawPaths[i])),dx=Math.max(0,q[0]-b[2],b[0]-q[2]),dy=Math.max(0,q[1]-b[3],b[1]-q[3]);
 // A late dot/crossbar may attach to a locked group without reopening it.
 if(dx<=GAP*.12&&dy<=GAP*.35&&b[2]>=q[0]-2&&b[0]<=q[2]+2){const d=dx+dy;if(d<cost){best=g;cost=d;}}
 }
 if(best)return best;
 const g=items.find(x=>x.id===current);if(!g||g.locked||g.line!==line)return null;
 const q=box(g.indices.flatMap(i=>rawPaths[i])),gap=b[0]-q[2],dy=Math.max(0,q[1]-b[3],b[1]-q[3]);
 return gap>=-GAP*.35&&gap<=GAP*.34&&dy<=GAP*.42&&h<=GAP*2.2?g:null;
}
function anchoredCandidate(raw,candidate,anchor){
 const a=box(raw.flat()),b=box(candidate.flat()),dx=anchor.x-b[0],dy=anchor.y-(b[1]+b[3])/2;
 // Do not allow the group to move into a neighbouring writing region or expand outward.
 const shift=candidate.map(p=>p.map(v=>[v[0]+dx,v[1]+dy,v[2]]));
 const c=box(shift.flat());if(c[0]<-1e-6||c[2]>W+1e-6||c[1]<-1e-6||c[3]>Math.max(H,a[3])+1e-6)return null;
 if(c[2]>a[2]+GAP*.12||c[1]<a[1]-GAP*.2||c[3]>a[3]+GAP*.2)return null;
 return shift;
}
function avoidsCollision(raw,candidate,obstacles,pad){
 const a=box(raw.flat()),b=box(candidate.flat());
 return obstacles.every(q=>boundsOverlap(b,q,pad)<=boundsOverlap(a,q,pad)+1e-6);
}
function correctGroup(g,onlyNew=false){
 const ids=g.indices.filter(i=>!onlyNew||!corrections.has(i));if(!ids.length)return;
 const raw=ids.map(i=>strokes[i]),v=values(),[size,strength]=v,existing=groups.filter(x=>x!==g).map(x=>groupBounds(x));
 if(onlyNew)for(const i of g.indices)if(!ids.includes(i))existing.push(box(corrections.get(i)?.p||strokes[i]));
 const a=box(raw.flat()),anchor=onlyNew?{x:a[0],y:(a[1]+a[3])/2}:g.anchor;
 let accepted=null;
 // Reduce the correction rather than push other words out of the way.
 for(const factor of [1,.5,.25]){
  const trial=[size,strength*factor,v[2]*factor,v[3]*factor,v[4]*factor,v[5]*factor];
  const c=cleanOne(raw,trial);if(!c)continue;const aligned=anchoredCandidate(raw,c,anchor);
  if(aligned&&avoidsCollision(raw,aligned,existing,size/2)){accepted=aligned;break;}
 }
 ids.forEach((i,j)=>corrections.set(i,{p:accepted?accepted[j]:strokes[i].map(q=>q.slice()),clean:!!accepted,size,strength}));
}
function lockGroup(g){if(!g||g.locked)return;correctGroup(g);g.locked=true;}
function registerGroup(index,line){
 let g=selectGroup(strokes[index],line,groups,currentGroup,strokes);
 if(!g){const b=box(strokes[index]);g={id:nextGroupId++,line,indices:[],anchor:{x:b[0],y:(b[1]+b[3])/2},locked:false};groups.push(g);}
 g.indices.push(index);const b=groupBounds(g,true);g.anchor={x:b[0],y:(b[1]+b[3])/2};currentGroup=g.id;
}

function compute(paths,v){settings=v;strokes=paths.map(p=>p.map(q=>[q.x,q.y,q.pressure??.5]));groups=[];currentGroup=null;nextGroupId=1;corrections.clear();const ids=[],anchors=new Map();let current=null,next=1;for(let i=0;i<strokes.length;i++){const p=strokes[i],b=box(p);let id=classifyLine(p,strokes.slice(0,i),ids,anchors,current);if(id===null){id=next++;anchors.set(id,{y:(b[1]+b[3])/2});}const a=anchors.get(id);if(b[3]-b[1]>=GAP*.18)a.y=a.y*.8+(b[1]+b[3])*.1;ids.push(id);current=id;registerGroup(i,id);}for(const g of groups)lockGroup(g);return strokes.map((p,i)=>corrections.get(i)||{p,clean:false,size:v[0],strength:v[1]});}
return compute;}
const cache=new WeakMap();
function prepare(paths,{width=560,grid=40,maxY=18000,settings=[2,1,0,1,1,1]}={}){const key=JSON.stringify([width,grid,maxY,settings,paths]);const old=cache.get(paths);if(old?.key===key)return old.result;const result=create(width,grid,maxY)(paths,settings);cache.set(paths,{key,result});return result;}
function paint(ctx,items){for(const {p,clean,size=2,strength=1} of items){if(!p.length)continue;ctx.beginPath();if(clean){const poly=PF(p,{size,thinning:.08*strength,smoothing:.35+.30*strength,streamline:.10+.15*strength,simulatePressure:false,last:true});if(poly.length){ctx.moveTo(...poly[0]);for(const q of poly.slice(1))ctx.lineTo(...q);ctx.closePath();ctx.fill();continue;}}ctx.lineWidth=size;ctx.lineCap=ctx.lineJoin='round';if(p.length===1){ctx.arc(p[0][0],p[0][1],size/2,0,Math.PI*2);ctx.fill();}else{ctx.moveTo(p[0][0],p[0][1]);for(const q of p.slice(1))ctx.lineTo(q[0],q[1]);ctx.stroke();}}}
globalThis.KolHandwriting=Object.freeze({prepare,paint});
})();