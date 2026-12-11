import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'

const initialDimension = { width: 700, height: 270 }
const axisFormat = new Intl.NumberFormat('fr', { maximumFractionDigits: 2 })

export default function ExecutionChart({ points }) {
  const chartPoints = points.flatMap((point, index) => {
    const previous = points[index - 1]
    return previous && point.position > previous.position + 1
      ? [{ elapsedSeconds: (previous.elapsedSeconds + point.elapsedSeconds) / 2, bpm: null }, point]
      : [point]
  })
  return <section className="panel execution-chart" aria-labelledby="execution-chart-title">
    <h2 id="execution-chart-title">Fréquence cardiaque</h2>
    {points.length === 0 ? <div className="execution-chart-empty">Les mesures reçues apparaîtront ici.</div>
      : <>
        <ResponsiveContainer width="100%" height={270} initialDimension={initialDimension}>
          <LineChart data={chartPoints} margin={{ top: 12, right: 18, bottom: 4, left: 0 }} accessibilityLayer>
            <CartesianGrid stroke="var(--rose)" vertical={false} />
            <XAxis dataKey="elapsedSeconds" type="number" unit=" s" domain={['dataMin', 'dataMax']} />
            <YAxis unit=" BPM" domain={['auto', 'auto']} width={102} tickFormatter={value => axisFormat.format(value)} />
            <Tooltip labelFormatter={value => value + ' s'} />
            <Line dataKey="bpm" name="BPM" stroke="var(--bordeaux)" strokeWidth={2}
              dot={points.length <= 100 ? { r: 3 } : false} isAnimationActive={false} />
          </LineChart>
        </ResponsiveContainer>
        <p className="secondary">{points.length} {points.length === 1 ? 'point affiché' : 'points affichés'}</p>
      </>}
  </section>
}
