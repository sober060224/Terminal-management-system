/**
 * 座位号生成规则，与后端 SeatGenerator / 数据库触发器逐字一致：
 * 每排 4 座，排号 A 起，第 27 排起使用两级字母（AA…AZ、BA…）；末排不足 4 座少几个。
 * 用于船舶管理里的座位配置图（新建船舶时还没有班次，不需要等后端生成座位）。
 */
const SEATS_PER_ROW = 4
const ROWS_PER_LEVEL = 26

export function rowLabel(rowNumber) {
    if (rowNumber <= ROWS_PER_LEVEL) {
        return String.fromCharCode(65 + rowNumber - 1)
    }
    const level = Math.floor((rowNumber - 1) / ROWS_PER_LEVEL)
    const withinLevel = (rowNumber - 1) % ROWS_PER_LEVEL
    return String.fromCharCode(65 + level - 1) + String.fromCharCode(65 + withinLevel)
}

export function seatNumbers(totalSeats) {
    const total = Number(totalSeats)
    if (!Number.isInteger(total) || total <= 0) return []
    const numbers = []
    for (let i = 1; i <= total; i += 1) {
        const rowNumber = Math.floor((i - 1) / SEATS_PER_ROW) + 1
        const seatInRow = ((i - 1) % SEATS_PER_ROW) + 1
        numbers.push(`${rowLabel(rowNumber)}${seatInRow}`)
    }
    return numbers
}
